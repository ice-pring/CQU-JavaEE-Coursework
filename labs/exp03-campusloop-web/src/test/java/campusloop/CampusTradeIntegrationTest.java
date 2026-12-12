package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.*;
import campusloop.authorization.*;
import campusloop.domain.*;
import campusloop.persistence.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// 从真实三身份种子验证校园准入、地址快照和两条履约路径，独立于历史范围策略样本。
final class CampusTradeIntegrationTest {
  @TempDir static Path directory;
  static Path baseline;
  static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC);
  Database db;
  CampusAccounts accounts;
  AddressBook addresses;
  ListingService listings;
  OrderService orders;
  CatalogRepository catalog;
  OrderRepository orderViews;

  static AccessSubject actor(long id) {
    return AccessSubject.assigned(id);
  }

  static String key() {
    return UUID.randomUUID().toString();
  }

  @BeforeAll
  static void baseline() throws Exception {
    baseline = directory.resolve("campus-baseline");
    try (var db = new Database(baseline)) {
      SeedData.initialize(db, CLOCK, true);
    }
  }

  @BeforeEach
  void prepare() throws Exception {
    Path file = directory.resolve(UUID.randomUUID().toString());
    Files.copy(Path.of(baseline + ".mv.db"), Path.of(file + ".mv.db"));
    db = new Database(file);
    accounts = new CampusAccounts(db, CLOCK);
    addresses = new AddressBook(db);
    listings = new ListingService(db, CLOCK);
    orders = new OrderService(db, CLOCK);
    catalog = new CatalogRepository(db);
    orderViews = new OrderRepository(db);
  }

  @AfterEach
  void close() {
    db.close();
  }

  long count(String sql, Object... parameters) {
    return db.read(
        c -> {
          try (var s = Sql.prepare(c, sql, parameters);
              var r = s.executeQuery()) {
            r.next();
            return r.getLong(1);
          }
        });
  }

  void fails(int code, org.junit.jupiter.api.function.Executable work) {
    assertEquals(code, assertThrows(BusinessException.class, work).getStatus());
  }

  long address(long user, String detail) {
    return addresses.save(
        actor(user),
        new PostalAddress(0, user, "测试同学", "13812345678", "重庆市沙坪坝区", detail, false, 0));
  }

  long listing(String modes) {
    long id =
        listings.publish(
            actor(2),
            new ListingDraft(
                "校园交易测试",
                "digital",
                "沙坪坝校区",
                "图书馆南门",
                new BigDecimal("88.50"),
                "良好",
                "实际检查后交付",
                "",
                modes),
            "assets/images/keyboard.jpg");
    listings.review(actor(5), id, 1, 1, "approve", "");
    return id;
  }

  Map<String, Object> delivery(long id) {
    return db.read(c -> FulfillmentStore.details(c, id));
  }

  @Test
  void migrationIsIdempotentAndLeavesExactlyThreeActiveIdentities() throws Exception {
    long revision = count("SELECT revision FROM auth_policy");
    long grants = count("SELECT COUNT(*) FROM auth_grant");
    SeedData.initialize(db, CLOCK, true);
    SeedData.initialize(db, CLOCK, true);
    assertEquals(revision, count("SELECT revision FROM auth_policy"));
    assertEquals(grants, count("SELECT COUNT(*) FROM auth_grant"));
    assertEquals(3, count("SELECT COUNT(*) FROM auth_role WHERE enabled=TRUE"));
    assertEquals(0, count("SELECT COUNT(*) FROM auth_role_edge"));
    assertEquals(
        0,
        count(
            "SELECT COUNT(*) FROM app_user WHERE enabled=TRUE AND username IN"
                + " ('suqing','campusreview','audit')"));
    assertEquals("20240001", catalog.user(1).username());
    assertEquals("ADMIN", catalog.user(6).kind());
  }

  @Test
  void demoPendingSamplesRemainReviewedAfterReinitialization() throws Exception {
    assertEquals(
        3,
        count(
            "SELECT COUNT(*) FROM listing WHERE id BETWEEN 901 AND 903 AND"
                + " status='PENDING_REVIEW'"));
    assertEquals(
        Set.of("虎溪校区", "沙坪坝校区"), Set.of(catalog.get(901).campus(), catalog.get(903).campus()));
    for (long id : new long[] {901, 902, 903})
      assertTrue(Files.isRegularFile(Path.of("src/main/webapp").resolve(catalog.get(id).image())));
    fails(404, () -> catalog.detail(901, actor(1)));
    listings.review(5, 901, 1, 1, "approve", "");
    SeedData.initialize(db, CLOCK, true);
    assertEquals("AVAILABLE", catalog.get(901).status());
    assertEquals(
        2,
        count(
            "SELECT COUNT(*) FROM listing WHERE id BETWEEN 901 AND 903 AND"
                + " status='PENDING_REVIEW'"));
    assertEquals(
        1, count("SELECT COUNT(*) FROM listing_event WHERE listing_id=901 AND action='submit'"));
  }

  @Test
  void studentAndStaffCredentialsUseSeparateEntrances() {
    assertEquals(1, accounts.login("20240001", "Demo123!", false));
    assertEquals(5, accounts.login("review", "Demo123!", true));
    fails(422, () -> accounts.login("20240001", "Demo123!", true));
    fails(422, () -> accounts.login("review", "Demo123!", false));
    fails(422, () -> accounts.login("suqing", "Demo123!", false));
    fails(422, () -> accounts.login("audit", "Demo123!", true));
  }

  @Test
  void rosterActivationBindsCampusAndConsumesCredential() {
    fails(422, () -> accounts.activate("20240005", "wrong", "昵称", "Password1!"));
    long id = accounts.activate("20240005", "Campus-20240005", "新同学", "Password1!");
    assertEquals("沙坪坝校区", catalog.user(id).campus());
    assertEquals(Set.of("MEMBER"), new AccessControl(db, CLOCK).assigned(id));
    assertEquals(id, accounts.login("20240005", "Password1!", false));
    fails(422, () -> accounts.activate("20240005", "Campus-20240005", "再建", "Password1!"));
    assertEquals(
        0,
        count(
            "SELECT COUNT(*) FROM student_roster WHERE student_no='20240005' AND"
                + " credential_hash<>''"));
  }

  @Test
  void unknownStudentCannotSelfRegisterAsFirstAdministrator() {
    fails(422, () -> accounts.activate("20249999", "anything", "昵称", "Password1!"));
    assertEquals(0, count("SELECT COUNT(*) FROM app_user WHERE username='20249999'"));
  }

  @Test
  void concurrentActivationCreatesOneAccount() throws Exception {
    var pool = Executors.newFixedThreadPool(2);
    var start = new CountDownLatch(1);
    try {
      var calls = new ArrayList<Future<Boolean>>();
      for (int i = 0; i < 2; i++)
        calls.add(
            pool.submit(
                () -> {
                  start.await();
                  try {
                    accounts.activate("20240005", "Campus-20240005", "新同学", "Password1!");
                    return true;
                  } catch (BusinessException e) {
                    assertEquals(422, e.getStatus());
                    return false;
                  }
                }));
      start.countDown();
      int successes = 0;
      for (var f : calls) if (f.get(20, TimeUnit.SECONDS)) successes++;
      assertEquals(1, successes);
      assertEquals(1, count("SELECT COUNT(*) FROM app_user WHERE username='20240005'"));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void administratorProvisionsRosterAndDedicatedWorkAccounts() {
    String credential = accounts.addStudent(actor(6), "20245555", "名单同学", "虎溪校区");
    long id = accounts.activate("20245555", credential, "昵称", "Password1!");
    assertEquals("虎溪校区", catalog.user(id).campus());
    accounts.addStaff(actor(6), "review_02", "审核二号", "REVIEWER", "Password1!");
    long staff = accounts.login("review_02", "Password1!", true);
    assertEquals(Set.of("REVIEWER"), new AccessControl(db, CLOCK).assigned(staff));
    fails(403, () -> accounts.addStudent(actor(5), "20246666", "越权", "虎溪校区"));
    fails(409, () -> accounts.addStudent(actor(6), "20245555", "重复", "虎溪校区"));
  }

  @Test
  void roleAssignmentCannotMixWorkAndStudentPurposes() {
    var governance = new GovernanceService(db, CLOCK);
    long revision = count("SELECT revision FROM auth_policy");
    fails(
        422,
        () ->
            governance.preview(
                actor(6),
                "session",
                new PolicyChange.Membership(1, Set.of("MEMBER", "REVIEWER"), Set.of()),
                revision));
    assertEquals(Set.of("MEMBER"), new AccessControl(db, CLOCK).assigned(1));
  }

  @Test
  void workAccountsCannotTradeEvenAfterImproperGrant() {
    db.transaction(
        c -> {
          for (long user : new long[] {5, 6})
            Sql.update(c, "INSERT INTO auth_user_role VALUES(?,'MEMBER')", user);
          return null;
        });
    for (long user : new long[] {5, 6}) {
      fails(403, () -> orders.create(user, 1, 1, key()));
      fails(
          403,
          () ->
              listings.publish(
                  user,
                  new ListingDraft("工作账号商品", "books", "虎溪校区", "南门", BigDecimal.ONE, "良好", "描述", ""),
                  "assets/images/keyboard.jpg"));
    }
  }

  @Test
  void campusForeignKeysAndListingLocationRemainIndependent() {
    long id = listing("BOTH");
    var old = catalog.user(2);
    new AccountService(db).update(2, 1, old.name(), "沙坪坝校区", old.color(), "");
    assertEquals("沙坪坝校区", catalog.get(id).campus());
    new AccountService(db).update(2, 2, old.name(), "虎溪校区", old.color(), "");
    assertEquals("沙坪坝校区", catalog.get(id).campus());
    assertThrows(
        RuntimeException.class,
        () ->
            db.transaction(c -> Sql.update(c, "UPDATE listing SET campus='未知校区' WHERE id=?", id)));
    assertThrows(
        RuntimeException.class,
        () -> db.transaction(c -> Sql.update(c, "UPDATE app_user SET campus='未知校区' WHERE id=1")));
  }

  @Test
  void addressOwnershipDefaultVersionAndRemovalAreConsistent() {
    long a = address(1, "第一宿舍"), b = address(1, "第二宿舍");
    assertTrue(addresses.list(actor(1)).get(0).preferred());
    var second =
        addresses.list(actor(1)).stream().filter(v -> v.id() == b).findFirst().orElseThrow();
    addresses.save(
        actor(1),
        new PostalAddress(
            b,
            1,
            second.recipient(),
            second.phone(),
            second.region(),
            second.detail(),
            true,
            second.version()));
    assertEquals(b, addresses.list(actor(1)).get(0).id());
    assertEquals(1, count("SELECT COUNT(*) FROM address_book WHERE user_id=1 AND is_default=TRUE"));
    fails(404, () -> addresses.remove(actor(2), a, 1));
    fails(409, () -> addresses.remove(actor(1), b, 1));
    addresses.remove(actor(1), b, 2);
    assertTrue(addresses.list(actor(1)).get(0).preferred());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "12345", "1381234567", "138123456789", "abcdefghijk"})
  void invalidPhoneIsRejected(String phone) {
    fails(422, () -> new PostalAddress(0, 1, "姓名", phone, "重庆市", "宿舍", true, 0));
  }

  @Test
  void unsupportedMethodAndForeignAddressLeaveNoReservation() {
    long id = listing("PICKUP"), own = address(1, "自用地址"), foreign = address(3, "第三方地址");
    fails(422, () -> orders.create(actor(1), id, 1, key(), new DeliverySelection("COURIER", own)));
    long courier = listing("COURIER");
    fails(
        404,
        () ->
            orders.create(actor(1), courier, 1, key(), new DeliverySelection("COURIER", foreign)));
    assertEquals(
        0, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id IN (?,?)", id, courier));
    assertTrue(catalog.get(courier).isAvailable());
    fails(422, () -> orders.create(actor(1), courier, 1, key(), DeliverySelection.pickup()));
  }

  @Test
  void courierReceiverSnapshotSurvivesAddressEditAndDeletion() {
    long a = address(1, "原收件地址"), id = listing("BOTH");
    String key = key();
    var selection = new DeliverySelection("COURIER", a);
    long order = orders.create(actor(1), id, 1, key, selection);
    assertTrue(orderViews.get(order, 1).isCourier());
    assertEquals("重庆市沙坪坝区 原收件地址", delivery(order).get("receiverAddress"));
    addresses.save(
        actor(1), new PostalAddress(a, 1, "新姓名", "13912345678", "重庆市渝北区", "新收件地址", true, 1));
    addresses.remove(actor(1), a, 2);
    assertEquals(order, orders.create(actor(1), id, 1, key, selection));
    assertEquals("测试同学", delivery(order).get("receiverName"));
    fails(409, () -> orders.create(actor(1), id, 1, key, DeliverySelection.pickup()));
  }

  @Test
  void courierShippingIsAtomicIdempotentAndBoundToSenderAddress() {
    long receiver = address(1, "买家宿舍"), sender = address(2, "卖家宿舍"), foreign = address(3, "第三人宿舍");
    long id =
        orders.create(
            actor(1), listing("COURIER"), 1, key(), new DeliverySelection("COURIER", receiver));
    orders.act(2, id, "accept", 1, key());
    fails(422, () -> orders.act(2, id, "handover", 2, key()));
    fails(
        404,
        () ->
            orders.act(
                actor(2),
                id,
                "handover",
                2,
                key(),
                new ShippingInput(foreign, "顺丰速运", "SF123456789")));
    assertEquals(OrderStatus.WAITING_HANDOVER, orderViews.get(id, 1).status());
    assertEquals("", delivery(id).get("tracking"));
    String key = key();
    var shipping = new ShippingInput(sender, "顺丰速运", "SF123456789");
    orders.act(actor(2), id, "handover", 2, key, shipping);
    orders.act(actor(2), id, "handover", 2, key, shipping);
    assertEquals("等待买家收货", orderViews.get(id, 1).getStatusLabel());
    assertEquals("SF123456789", delivery(id).get("tracking"));
    addresses.remove(actor(2), sender, 1);
    assertEquals("重庆市沙坪坝区 卖家宿舍", delivery(id).get("senderAddress"));
    orders.act(1, id, "confirm", 3, key());
    assertEquals(OrderStatus.COMPLETED, orderViews.get(id, 1).status());
    assertEquals(
        1, count("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='handover'", id));
  }

  @Test
  void pickupCompletesWithoutAddressAndKeepsChosenMethod() {
    long listing = listing("BOTH"),
        id = orders.create(actor(1), listing, 1, key(), DeliverySelection.pickup());
    assertFalse(orderViews.get(id, 1).isCourier());
    orders.act(2, id, "accept", 1, key());
    assertEquals("等待见面交接", orderViews.get(id, 1).getStatusLabel());
    fails(
        422,
        () ->
            orders.act(
                actor(2), id, "handover", 2, key(), new ShippingInput(1000, "快递", "SF123456")));
    orders.act(2, id, "handover", 2, key());
    orders.act(1, id, "confirm", 3, key());
    assertEquals(OrderStatus.COMPLETED, orderViews.get(id, 1).status());
    assertEquals("SOLD", catalog.get(listing).status());
  }

  @Test
  void addressLimitAndConcurrentDefaultSelectionStayConsistent() throws Exception {
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> address(1, "并发地址一"));
      var second = pool.submit(() -> address(1, "并发地址二"));
      first.get(15, TimeUnit.SECONDS);
      second.get(15, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
    assertEquals(2, addresses.list(actor(1)).size());
    assertEquals(1, count("SELECT COUNT(*) FROM address_book WHERE user_id=1 AND is_default=TRUE"));
    for (int i = 2; i < 20; i++) address(1, "地址" + i);
    fails(422, () -> address(1, "超出数量"));
    assertEquals(20, addresses.list(actor(1)).size());
  }

  @Test
  void competingPickupAndCourierRequestsReserveExactlyOneOrder() throws Exception {
    long listing = listing("BOTH"), receiver = address(3, "快递地址");
    var pool = Executors.newFixedThreadPool(2);
    var start = new CountDownLatch(1);
    try {
      var calls = new ArrayList<Future<Long>>();
      for (long buyer : new long[] {1, 3})
        calls.add(
            pool.submit(
                () -> {
                  start.await();
                  try {
                    return orders.create(
                        actor(buyer),
                        listing,
                        1,
                        key(),
                        buyer == 1
                            ? DeliverySelection.pickup()
                            : new DeliverySelection("COURIER", receiver));
                  } catch (BusinessException conflict) {
                    assertEquals(409, conflict.getStatus());
                    return 0L;
                  }
                }));
      start.countDown();
      var ids = new ArrayList<Long>();
      for (var call : calls) {
        long id = call.get(15, TimeUnit.SECONDS);
        if (id > 0) ids.add(id);
      }
      assertEquals(1, ids.size());
      var order = db.read(c -> OrderRepository.get(c, ids.get(0), false));
      assertEquals(order.buyerId() == 3, order.isCourier());
      assertEquals(1, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=?", listing));
      assertEquals(1, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=?", listing));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void failedShippingEventRollsBackStatusSnapshotAndReceiptTogether() {
    long receiver = address(1, "收件"), sender = address(2, "寄件");
    long id =
        orders.create(
            actor(1), listing("COURIER"), 1, key(), new DeliverySelection("COURIER", receiver));
    orders.act(2, id, "accept", 1, key());
    db.read(
        c -> {
          Sql.update(
              c,
              "ALTER TABLE order_event ADD CONSTRAINT reject_new_shipping CHECK(order_id<>"
                  + id
                  + " OR action<>'handover')");
          return null;
        });
    var input = new ShippingInput(sender, "顺丰速运", "SF123456789");
    String key = key();
    assertThrows(RuntimeException.class, () -> orders.act(actor(2), id, "handover", 2, key, input));
    assertEquals(OrderStatus.WAITING_HANDOVER, orderViews.get(id, 1).status());
    assertEquals("", delivery(id).get("senderAddress"));
    assertEquals("", delivery(id).get("tracking"));
    assertEquals(0, count("SELECT COUNT(*) FROM request_result WHERE request_key=?", key));
    db.read(
        c -> {
          Sql.update(c, "ALTER TABLE order_event DROP CONSTRAINT reject_new_shipping");
          return null;
        });
    orders.act(actor(2), id, "handover", 2, key, input);
    assertEquals(OrderStatus.WAITING_CONFIRMATION, orderViews.get(id, 1).status());
  }

  @Test
  void consistencyChecksLocateIncompleteCourierSnapshots() {
    long receiver = address(1, "地址"),
        id =
            orders.create(
                actor(1), listing("COURIER"), 1, key(), new DeliverySelection("COURIER", receiver));
    db.transaction(
        c -> {
          Sql.update(
              c,
              "UPDATE trade_order SET receiver_name='',status='WAITING_CONFIRMATION' WHERE id=?",
              id);
          return null;
        });
    var findings =
        db.snapshot(
            c ->
                new campusloop.reliability.ConsistencyChecks(null)
                    .inspect(c, LocalDateTime.now(CLOCK)));
    assertEquals(
        "ERROR",
        findings.stream()
            .filter(f -> f.code().equals("courier-receiver"))
            .findFirst()
            .orElseThrow()
            .severity());
    assertEquals(
        "ERROR",
        findings.stream()
            .filter(f -> f.code().equals("courier-shipment"))
            .findFirst()
            .orElseThrow()
            .severity());
  }

  @Test
  void freshNormalWorkspaceUsesLocallyProvisionedAdministrator() throws Exception {
    Path path = directory.resolve("normal").resolve("campusloop");
    Files.createDirectories(path.getParent());
    try (var normal = new Database(path)) {
      SeedData.initialize(normal, CLOCK, false);
      String credentials = Files.readString(path.getParent().resolve("initial-accounts.txt"));
      assertTrue(credentials.contains("admin : Init-"));
      var service = new CampusAccounts(normal, CLOCK);
      fails(422, () -> service.activate("20240001", "guess", "任何人", "Password1!"));
      assertEquals(
          1,
          normal.<Integer>read(
              c -> {
                try (var s =
                        Sql.prepare(c, "SELECT COUNT(*) FROM app_user WHERE account_kind='ADMIN'");
                    var r = s.executeQuery()) {
                  r.next();
                  return r.getInt(1);
                }
              }));
    }
  }
}
