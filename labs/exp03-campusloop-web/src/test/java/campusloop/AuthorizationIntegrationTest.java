package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.*;
import campusloop.authorization.*;
import campusloop.persistence.*;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// 每个用例从已关闭的基准文件复制独立真实数据库，避免治理修改相互污染。
final class AuthorizationIntegrationTest {
  @TempDir static Path directory;
  private static Path baseline;
  private Database db;
  private MutableClock clock;
  private GovernanceService governance;
  private AccessControl access;
  private ListingService listings;
  private OrderService trading;
  private CatalogRepository catalog;
  private OrderRepository orders;
  private final AccessSubject admin = subject(6, "ADMIN");

  private static AccessSubject subject(long user, String... roots) {
    return AccessSubject.session(user, Set.of(roots), UUID.randomUUID().toString());
  }

  @BeforeAll
  static void baseline() throws Exception {
    baseline = directory.resolve("baseline");
    try (var database = new Database(baseline)) {
      SeedData.initialize(
          database, Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC), true);
      ScopedPolicyFixture.install(database);
    }
  }

  @BeforeEach
  void prepare() throws Exception {
    Path file = directory.resolve(UUID.randomUUID().toString());
    Files.copy(Path.of(baseline + ".mv.db"), Path.of(file + ".mv.db"));
    db = new Database(file);
    clock = new MutableClock();
    governance = new GovernanceService(db, clock);
    access = new AccessControl(db, clock);
    listings = new ListingService(db, clock);
    trading = new OrderService(db, clock);
    catalog = new CatalogRepository(db);
    orders = new OrderRepository(db);
  }

  @AfterEach
  void close() {
    if (db != null) db.close();
  }

  private long revision() {
    return db.read(c -> PolicyState.load(c).revision());
  }

  private long count(String sql, Object... args) {
    return db.read(
        c -> {
          try (var statement = Sql.prepare(c, sql, args);
              var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
          }
        });
  }

  private void fails(int code, org.junit.jupiter.api.function.Executable work) {
    assertEquals(code, assertThrows(BusinessException.class, work).getStatus());
  }

  private long item(long seller, String campus) {
    long id =
        listings.publish(
            seller == 7 ? 2 : seller,
            new ListingDraft(
                "授权测试商品", "digital", campus, "教学楼前", new BigDecimal("88.50"), "良好", "现场检查功能。", ""),
            "assets/images/keyboard.jpg");
    // 旧工作账号名下的历史记录用于范围求并集测试；专用账号当前已停止发布。
    if (seller == 7)
      db.transaction(c -> Sql.update(c, "UPDATE listing SET seller_id=7 WHERE id=?", id));
    return id;
  }

  private boolean allowed(AccessSubject subject, Permission permission, AccessTarget target) {
    return db.snapshot(
        c ->
            AccessControl.allows(
                PolicyState.actor(c, subject.userId()), subject, permission, target));
  }

  private PolicyChange.RolePolicy role(String code, Set<String> parents, List<Grant> grants) {
    return new PolicyChange.RolePolicy(code, code, true, parents, Set.of(), grants);
  }

  private PolicyChange.RolePolicy scopedReviewer(String scope) {
    return role(
        "REVIEWER",
        Set.of("MEMBER"),
        List.of(
            new Grant("REVIEWER", Permission.REVIEW_READ, scope, ""),
            new Grant("REVIEWER", Permission.REVIEW_WRITE, scope, "")));
  }

  private long apply(PolicyChange change) {
    var preview = governance.preview(admin, "admin-session", change, revision());
    return governance.submit(admin, "admin-session", preview.getToken());
  }

  private void fixtureRole(
      String role, Permission permission, String scope, String reference, long user) {
    db.governance(
        c -> {
          Sql.update(c, "INSERT INTO auth_role VALUES(?,?,TRUE)", role, role);
          Sql.update(
              c,
              "INSERT INTO auth_grant VALUES(?,?,?,?)",
              role,
              permission.code(),
              scope,
              reference);
          Sql.update(c, "INSERT INTO auth_user_role VALUES(?,?)", user, role);
          return null;
        });
  }

  @Test
  void legacyRoleFlagIsNotAnAuthorizationSource() {
    db.governance(
        c -> {
          Sql.update(c, "UPDATE app_user SET initial_role='ADMIN' WHERE id=1");
          Sql.update(c, "UPDATE app_user SET initial_role='MEMBER' WHERE id=5");
          return null;
        });
    assertFalse(allowed(subject(1, "MEMBER"), Permission.IAM, AccessTarget.system()));
    assertTrue(
        allowed(
            subject(5, "REVIEWER"), Permission.REVIEW_READ, AccessTarget.listing(catalog.get(3))));
  }

  @Test
  void restartDoesNotRegrantRevokedRoles() throws Exception {
    db.governance(
        c -> {
          Sql.update(c, "DELETE FROM auth_user_role WHERE user_id=7");
          return null;
        });
    SeedData.initialize(db, clock, true);
    assertTrue(access.assigned(7).isEmpty());
    assertFalse(
        allowed(subject(7, "CAMPUS_REVIEWER"), Permission.REVIEW_READ, AccessTarget.entryPoint()));
  }

  @Test
  void forgedAndInheritedRootsCannotBeActivatedAsDirectAssignments() {
    assertFalse(allowed(subject(1, "ADMIN"), Permission.IAM, AccessTarget.system()));
    assertFalse(allowed(subject(7, "MEMBER"), Permission.ORDER_READ, AccessTarget.entryPoint()));
    fails(409, () -> access.activate(subject(7, "CAMPUS_REVIEWER"), Set.of("MEMBER")));
    fails(409, () -> access.activate(subject(1, "MEMBER"), Set.of("ADMIN")));
  }

  @Test
  void selectingNoRolesStaysEmptyAndCannotCreateOrders() {
    access.activate(subject(1, "MEMBER"), Set.of());
    AccessSubject empty = subject(1);
    assertFalse(allowed(empty, Permission.ORDER_CREATE, AccessTarget.entryPoint()));
    fails(403, () -> trading.create(empty, 1, 1, UUID.randomUUID().toString()));
    assertEquals(0, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=1"));
    assertEquals(1, revision());
  }

  @Test
  void disabledParentStopsItsPathWhileChildOwnGrantsRemain() {
    var current = db.read(c -> PolicyState.load(c));
    apply(
        new PolicyChange.RolePolicy(
            "MEMBER",
            "校园用户",
            false,
            Set.of(),
            Set.of(),
            current.grants().stream().filter(g -> g.role().equals("MEMBER")).toList()));
    AccessSubject reviewer = subject(5, "REVIEWER");
    assertFalse(allowed(reviewer, Permission.ORDER_CREATE, AccessTarget.entryPoint()));
    assertTrue(allowed(reviewer, Permission.REVIEW_READ, AccessTarget.entryPoint()));
  }

  @Test
  void roleCycleIsRejectedAndRecordedAfterRollback() {
    var state = db.read(c -> PolicyState.load(c));
    var change =
        new PolicyChange.RolePolicy(
            "MEMBER",
            "循环测试",
            true,
            Set.of("REVIEWER"),
            Set.of(),
            state.grants().stream().filter(g -> g.role().equals("MEMBER")).toList());
    fails(409, () -> governance.preview(admin, "s", change, 1));
    assertEquals(0, count("SELECT COUNT(*) FROM auth_role_edge WHERE child_code='MEMBER'"));
    assertEquals(1, revision());
    assertEquals(1, count("SELECT COUNT(*) FROM auth_audit WHERE result='REJECTED'"));
  }

  @Test
  void inheritedRoleMutexIsValidatedAgainstAllAssignedUsers() {
    fixtureRole("ROLE_A", Permission.AUDIT, "OWN", "", 1);
    fixtureRole("ROLE_B", Permission.ORDER_READ, "OWN", "", 1);
    db.governance(
        c -> {
          Sql.update(c, "INSERT INTO auth_role VALUES('CHILD_A','继承角色',TRUE)");
          Sql.update(c, "INSERT INTO auth_role_edge VALUES('CHILD_A','ROLE_A')");
          Sql.update(c, "DELETE FROM auth_user_role WHERE user_id=1 AND role_code='ROLE_A'");
          Sql.update(c, "INSERT INTO auth_user_role VALUES(1,'CHILD_A')");
          return null;
        });
    var change =
        new PolicyChange.RolePolicy(
            "ROLE_B",
            "角色B",
            true,
            Set.of(),
            Set.of("ROLE_A"),
            List.of(new Grant("ROLE_B", Permission.ORDER_READ, "OWN", "")));
    fails(409, () -> governance.preview(admin, "s", change, 1));
    assertEquals(0, count("SELECT COUNT(*) FROM auth_role_mutex"));
  }

  @Test
  void lastAdministratorCannotBeRemovedDisabledOrLoseIamGrant() {
    fails(
        409,
        () ->
            governance.preview(admin, "s", new PolicyChange.Membership(6, Set.of(), Set.of()), 1));
    fails(
        409,
        () ->
            governance.preview(admin, "s", new PolicyChange.AccountState(6, "disable", "边界验证"), 1));
    fails(
        409,
        () ->
            governance.preview(
                admin, "s", role("ADMIN", Set.of("REVIEWER", "AUDITOR"), List.of()), 1));
    assertTrue(catalog.user(6).enabled());
    assertTrue(allowed(admin, Permission.IAM, AccessTarget.system()));
    assertEquals(1, revision());
  }

  @Test
  void administratorCanStepDownWhenAnotherEffectiveAdministratorRemains() {
    db.governance(
        c -> {
          Sql.update(c, "UPDATE app_user SET account_kind='ADMIN' WHERE id=7");
          Sql.update(c, "INSERT INTO auth_user_role VALUES(7,'ADMIN')");
          return null;
        });
    apply(new PolicyChange.Membership(6, Set.of(), Set.of()));
    assertFalse(allowed(admin, Permission.IAM, AccessTarget.system()));
    assertTrue(allowed(subject(7, "ADMIN"), Permission.IAM, AccessTarget.system()));
  }

  @Test
  void managedCampusIsIndependentOfPersonalCampus() {
    long tiger = item(2, "虎溪校区"), sand = item(2, "沙坪坝校区");
    AccessSubject reviewer = subject(7, "CAMPUS_REVIEWER");
    db.transaction(c -> Sql.update(c, "UPDATE app_user SET campus='沙坪坝校区' WHERE id=7"));
    assertTrue(allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(tiger))));
    assertFalse(allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(sand))));
    apply(new PolicyChange.Membership(7, Set.of("CAMPUS_REVIEWER"), Set.of("沙坪坝校区")));
    assertFalse(
        allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(tiger))));
    assertTrue(allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(sand))));
  }

  @Test
  void scopesOfDifferentPermissionsCannotBeBorrowedForApproval() {
    long first = item(2, "虎溪校区"), second = item(2, "沙坪坝校区");
    apply(
        role(
            "REVIEWER",
            Set.of("MEMBER"),
            List.of(
                new Grant("REVIEWER", Permission.REVIEW_READ, "ALL", ""),
                new Grant("REVIEWER", Permission.REVIEW_WRITE, "ITEM", Long.toString(first)))));
    var reviewer = subject(5, "REVIEWER");
    assertTrue(
        allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(second))));
    fails(403, () -> listings.review(reviewer, second, 1, 1, "approve", ""));
    assertEquals("PENDING_REVIEW", catalog.get(second).status());
    listings.review(reviewer, first, 1, 1, "approve", "");
    assertEquals("AVAILABLE", catalog.get(first).status());
  }

  @Test
  void ownAndCampusUnionOnlyCombineWithinTheSameReadPermission() {
    long own = item(7, "沙坪坝校区"), tiger = item(2, "虎溪校区"), sand = item(2, "沙坪坝校区");
    fixtureRole("OWN_REVIEW", Permission.REVIEW_READ, "OWN", "", 7);
    var reviewer = subject(7, "CAMPUS_REVIEWER", "OWN_REVIEW");
    assertTrue(allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(own))));
    assertTrue(allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(tiger))));
    assertFalse(allowed(reviewer, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(sand))));
    assertFalse(allowed(reviewer, Permission.REVIEW_WRITE, AccessTarget.listing(catalog.get(own))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"OWN", "CAMPUS", "ITEM", "ALL"})
  void sqlReviewFilteringEqualsObjectEngineForEveryScope(String scope) {
    long first = item(2, "虎溪校区");
    item(2, "沙坪坝校区");
    item(7, "沙坪坝校区");
    fixtureRole(
        "SCOPE_TEST",
        Permission.REVIEW_READ,
        scope,
        "ITEM".equals(scope) ? Long.toString(first) : "",
        7);
    var reader = subject(7, "SCOPE_TEST");
    Set<Long> expected = new HashSet<>();
    for (long id :
        db.read(
            c -> {
              List<Long> ids = new ArrayList<>();
              try (var statement =
                      Sql.prepare(c, "SELECT id FROM listing WHERE status='PENDING_REVIEW'");
                  var rows = statement.executeQuery()) {
                while (rows.next()) ids.add(rows.getLong(1));
              }
              return ids;
            }))
      if (allowed(reader, Permission.REVIEW_READ, AccessTarget.listing(catalog.get(id))))
        expected.add(id);
    var page = catalog.pending(reader, 1);
    Set<Long> actual = new HashSet<>();
    for (Object value : (List<?>) page.get("items"))
      actual.add(((campusloop.domain.Listing) value).id());
    assertEquals(expected, actual);
    assertEquals((long) expected.size(), page.get("total"));
  }

  @Test
  void itemScopedOrderListDetailAndCompletedAmountAgree() {
    fixtureRole("ITEM_READER", Permission.ORDER_READ, "ITEM", "10", 8);
    var reader = subject(8, "ITEM_READER");
    var page = orders.page(reader, "all", "all", "", 1, true);
    assertEquals(1L, page.get("total"));
    assertEquals("150.00", page.get("completedAmount"));
    assertEquals(2, orders.get(2, reader).id());
    fails(404, () -> orders.get(1, reader));
    assertEquals(0L, orders.page(reader, "all", "all", "", 1, false).get("total"));
  }

  @Test
  void broadReadNeverLetsAnAuditorFulfillSomeoneElsesOrder() {
    var auditor = subject(8, "AUDITOR");
    assertEquals(1, orders.get(1, auditor).id());
    fails(403, () -> trading.act(auditor, 1, "handover", 1, UUID.randomUUID().toString()));
    assertEquals("WAITING_HANDOVER", orders.get(1, 1).status().name());
    assertFalse(
        allowed(auditor, Permission.ORDER_HANDOVER, AccessTarget.order(orders.get(1, auditor))));
    // 即便单独授予全范围动作，参与身份规则仍由真实执行链核验。
    fixtureRole("BROAD_ACTION", Permission.ORDER_HANDOVER, "ALL", "", 8);
    var denial =
        assertThrows(
            AccessDenied.class,
            () ->
                trading.act(
                    subject(8, "BROAD_ACTION"), 1, "handover", 1, UUID.randomUUID().toString()));
    assertTrue(denial.getMessage().contains("账号"));
    fixtureRole("PARTICIPANT_TEST", Permission.ORDER_HANDOVER, "ALL", "", 3);
    var participation =
        assertThrows(
            AccessDenied.class,
            () ->
                trading.act(
                    subject(3, "PARTICIPANT_TEST"),
                    1,
                    "handover",
                    1,
                    UUID.randomUUID().toString()));
    assertTrue(participation.getMessage().contains("参与身份"));
    assertEquals("WAITING_HANDOVER", orders.get(1, 1).status().name());
  }

  @Test
  void auditListCountAndDetailRespectItemScope() {
    fixtureRole("ITEM_AUDIT", Permission.AUDIT, "ITEM", "9", 8);
    long visible =
        db.transaction(
            c ->
                AuditStore.write(
                    c,
                    subject(1, "MEMBER"),
                    "test:visible",
                    AccessTarget.order(OrderRepository.get(c, 1, false)),
                    "SUCCESS",
                    1,
                    "可见审计",
                    "测试",
                    clock));
    long hidden =
        db.transaction(
            c ->
                AuditStore.write(
                    c,
                    subject(1, "MEMBER"),
                    "test:hidden",
                    AccessTarget.order(OrderRepository.get(c, 2, false)),
                    "SUCCESS",
                    1,
                    "其他商品",
                    "测试",
                    clock));
    var reader = subject(8, "ITEM_AUDIT");
    var views = new GovernanceRepository(db);
    assertEquals(1L, views.audit(reader, "", "all", 1, null).get("total"));
    assertEquals(1L, views.audit(reader, "", "all", 1, visible).get("total"));
    fails(404, () -> views.audit(reader, "", "all", 1, hidden));
  }

  @Test
  void previewRollsBackAllProposedChangesAndRecordsCompleteEvidence() {
    var preview = governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1);
    assertTrue(preview.getLost() > 0);
    assertEquals(0, preview.getGained());
    assertEquals(
        2,
        count("SELECT COUNT(*) FROM auth_grant WHERE role_code='REVIEWER' AND scope_kind='ALL'"));
    assertEquals(1, revision());
    assertEquals(1, count("SELECT COUNT(*) FROM auth_audit WHERE result='PREVIEW'"));
    String evidence =
        db.read(
            c -> {
              try (var statement =
                      Sql.prepare(c, "SELECT evidence FROM auth_audit WHERE result='PREVIEW'");
                  var rows = statement.executeQuery()) {
                rows.next();
                return rows.getString(1);
              }
            });
    assertTrue(evidence.contains("完整授权变化"));
    assertTrue(evidence.contains("变更前"));
    assertFalse(evidence.contains("password_hash"));
    assertFalse(evidence.contains("600000:"));
  }

  @Test
  void optimizedPreviewHasSameDifferencesAsBruteForceEngine() {
    PolicyChange change = scopedReviewer("CAMPUS");
    long expected =
        db.governance(
            c -> {
              var before = PolicyState.load(c);
              var point = c.setSavepoint();
              try {
                change.apply(c, admin, clock);
                var after = PolicyState.load(c);
                long differences = 0;
                var engine = new AuthorizationEngine();
                for (var user : before.users().values())
                  for (Permission permission :
                      List.of(Permission.REVIEW_READ, Permission.REVIEW_WRITE)) {
                    var subject = AccessSubject.assigned(user.id());
                    try (var statement = Sql.prepare(c, "SELECT id FROM listing");
                        var rows = statement.executeQuery()) {
                      while (rows.next()) {
                        var target =
                            AccessTarget.listing(CatalogRepository.get(c, rows.getLong(1), false));
                        if (engine.decide(before, subject, permission, target).allowed()
                            != engine.decide(after, subject, permission, target).allowed())
                          differences++;
                      }
                    }
                  }
                return differences;
              } finally {
                c.rollback(point);
                c.releaseSavepoint(point);
              }
            });
    assertEquals(expected, governance.preview(admin, "s", change, 1).getChangedCount());
  }

  @Test
  void roleLabelOnlyChangeNeedsNoObjectComparisons() {
    var before = db.read(c -> PolicyState.load(c));
    var change =
        new PolicyChange.RolePolicy(
            "REVIEWER",
            "审核工作组",
            true,
            Set.of("MEMBER"),
            Set.of(),
            before.grants().stream().filter(g -> g.role().equals("REVIEWER")).toList());
    var preview = governance.preview(admin, "s", change, 1);
    assertEquals(0, preview.getComparisons());
    assertEquals(0, preview.getChangedCount());
    assertEquals(2, governance.submit(admin, "s", preview.getToken()));
  }

  @Test
  void previewBindsActorSessionRootsAndExpiryBoundary() {
    db.governance(
        c -> {
          Sql.update(c, "UPDATE app_user SET account_kind='ADMIN' WHERE id=7");
          Sql.update(c, "INSERT INTO auth_user_role VALUES(7,'ADMIN')");
          return null;
        });
    var preview = governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1);
    fails(409, () -> governance.get(subject(7, "ADMIN"), "s", preview.getToken()));
    fails(409, () -> governance.get(admin, "different", preview.getToken()));
    fails(409, () -> governance.get(subject(6, "ADMIN", "MEMBER"), "s", preview.getToken()));
    clock.advance(299);
    assertSame(preview, governance.get(admin, "s", preview.getToken()));
    clock.advance(1);
    fails(409, () -> governance.submit(admin, "s", preview.getToken()));
    assertEquals(1, revision());
  }

  @Test
  void anotherPolicyCommitInvalidatesOldPreview() {
    var old = governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1);
    apply(new PolicyChange.Membership(7, Set.of("CAMPUS_REVIEWER"), Set.of("沙坪坝校区")));
    fails(409, () -> governance.submit(admin, "s", old.getToken()));
    assertEquals(2, revision());
    assertEquals(
        2,
        count("SELECT COUNT(*) FROM auth_grant WHERE role_code='REVIEWER' AND scope_kind='ALL'"));
  }

  @Test
  void repeatAndConcurrentPreviewSubmissionChangePolicyOnlyOnce() throws Exception {
    var preview = governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1);
    var workers = Executors.newFixedThreadPool(2);
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try {
      List<java.util.concurrent.Future<Long>> results = new ArrayList<>();
      for (int index = 0; index < 2; index++)
        results.add(
            workers.submit(
                () -> {
                  ready.countDown();
                  assertTrue(start.await(10, TimeUnit.SECONDS));
                  return governance.submit(admin, "s", preview.getToken());
                }));
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      for (var result : results) assertEquals(2L, result.get(15, TimeUnit.SECONDS));
      assertEquals(2, governance.submit(admin, "s", preview.getToken()));
      assertEquals(2, revision());
      assertEquals(1, count("SELECT COUNT(*) FROM auth_audit WHERE action='policy:commit'"));
    } finally {
      start.countDown();
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void sessionDisposalAndRoleRevocationRemoveAccessToOldPreview() {
    var preview = governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1);
    governance.discardSession("s");
    fails(409, () -> governance.get(admin, "s", preview.getToken()));
    var another = governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1);
    db.governance(
        c -> {
          Sql.update(c, "INSERT INTO auth_user_role VALUES(1,'ADMIN')");
          Sql.update(c, "DELETE FROM auth_user_role WHERE user_id=6");
          Sql.update(c, "UPDATE auth_policy SET revision=revision+1");
          return null;
        });
    fails(403, () -> governance.get(admin, "s", another.getToken()));
  }

  @Test
  void snapshotRestoreIsPreviewedAndRestoresEntireRolePolicy() {
    long snapshot = governance.snapshot(admin, "REVIEWER", "调整前");
    apply(scopedReviewer("CAMPUS"));
    var preview = governance.restorePreview(admin, "s", snapshot, 2);
    assertTrue(preview.getGained() > 0);
    assertEquals(3, governance.submit(admin, "s", preview.getToken()));
    assertEquals(
        2,
        count("SELECT COUNT(*) FROM auth_grant WHERE role_code='REVIEWER' AND scope_kind='ALL'"));
    assertEquals(
        1,
        count(
            "SELECT COUNT(*) FROM auth_role_edge WHERE child_code='REVIEWER' AND"
                + " parent_code='MEMBER'"));
  }

  @Test
  void restoringSnapshotRechecksCurrentGraphRatherThanBypassingCycleConstraint() {
    fixtureRole("PARENT_ROLE", Permission.ORDER_READ, "OWN", "", 1);
    fixtureRole("CHILD_ROLE", Permission.ORDER_READ, "OWN", "", 2);
    db.governance(
        c -> {
          Sql.update(c, "INSERT INTO auth_role_edge VALUES('CHILD_ROLE','PARENT_ROLE')");
          return null;
        });
    long snapshot = governance.snapshot(admin, "CHILD_ROLE", "有父角色的快照");
    apply(
        role(
            "CHILD_ROLE",
            Set.of(),
            List.of(new Grant("CHILD_ROLE", Permission.ORDER_READ, "OWN", ""))));
    apply(
        role(
            "PARENT_ROLE",
            Set.of("CHILD_ROLE"),
            List.of(new Grant("PARENT_ROLE", Permission.ORDER_READ, "OWN", ""))));
    fails(409, () -> governance.restorePreview(admin, "s", snapshot, revision()));
    assertEquals(0, count("SELECT COUNT(*) FROM auth_role_edge WHERE child_code='CHILD_ROLE'"));
  }

  @Test
  void freezePreviewDoesNotWithdrawUntilCommitAndExistingOrderCanFinish() {
    long pending = item(2, "虎溪校区");
    var preview =
        governance.preview(admin, "s", new PolicyChange.AccountState(2, "freeze", "先处理已有交接"), 1);
    assertEquals(5, preview.getChangedListings());
    assertFalse(catalog.user(2).frozen());
    assertEquals("AVAILABLE", catalog.get(1).status());
    governance.submit(admin, "s", preview.getToken());
    assertTrue(catalog.user(2).frozen());
    assertEquals("WITHDRAWN", catalog.get(pending).status());
    assertEquals("RESERVED", catalog.get(9).status());
    fails(403, () -> item(2, "虎溪校区"));
    trading.act(subject(2, "MEMBER"), 1, "handover", 1, UUID.randomUUID().toString());
    trading.act(subject(1, "MEMBER"), 1, "confirm", 2, UUID.randomUUID().toString());
    assertEquals("COMPLETED", orders.get(1, 1).status().name());
    apply(new PolicyChange.AccountState(2, "unfreeze", "交接已完成"));
    assertFalse(catalog.user(2).frozen());
    assertEquals("WITHDRAWN", catalog.get(1).status());
  }

  @Test
  void disablingAccountWithOpenOrderIsRejectedWithoutStatusChanges() {
    fails(
        409,
        () ->
            governance.preview(admin, "s", new PolicyChange.AccountState(2, "disable", "测试停用"), 1));
    assertTrue(catalog.user(2).enabled());
    assertEquals("AVAILABLE", catalog.get(1).status());
    assertEquals(1, revision());
  }

  @Test
  void successAuditFailureRollsBackOrderAndReservation() {
    db.read(
        c -> {
          Sql.update(
              c,
              "ALTER TABLE auth_audit ADD CONSTRAINT test_audit_failure"
                  + " CHECK(action<>'order:create') NOCHECK");
          return null;
        });
    var failure =
        assertThrows(
            TransactionFailure.class,
            () -> trading.create(subject(1, "MEMBER"), 1, 1, UUID.randomUUID().toString()));
    assertEquals(TransactionFailure.Outcome.ROLLED_BACK, failure.outcome());
    assertEquals(0, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=1"));
    assertEquals("AVAILABLE", catalog.get(1).status());
    assertEquals(0, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=1"));
  }

  @Test
  void governanceAuditFailureRollsBackVersionAndCanRetryOriginalPreview() {
    var preview = governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1);
    db.read(
        c -> {
          Sql.update(
              c,
              "ALTER TABLE auth_audit ADD CONSTRAINT test_policy_audit_failure"
                  + " CHECK(action<>'policy:commit') NOCHECK");
          return null;
        });
    var failure =
        assertThrows(
            TransactionFailure.class, () -> governance.submit(admin, "s", preview.getToken()));
    assertEquals(TransactionFailure.Outcome.ROLLED_BACK, failure.outcome());
    assertEquals(1, revision());
    assertEquals(
        2,
        count("SELECT COUNT(*) FROM auth_grant WHERE role_code='REVIEWER' AND scope_kind='ALL'"));
    db.read(
        c -> {
          Sql.update(c, "ALTER TABLE auth_audit DROP CONSTRAINT test_policy_audit_failure");
          return null;
        });
    assertEquals(2, governance.submit(admin, "s", preview.getToken()));
  }

  @Test
  void governanceRevocationCommitsBeforeWaitingBusinessRequest() throws Exception {
    var state = db.read(c -> PolicyState.load(c));
    var change =
        role(
            "MEMBER",
            Set.of(),
            state.grants().stream()
                .filter(g -> g.role().equals("MEMBER") && g.permission() != Permission.ORDER_CREATE)
                .toList());
    var preview = governance.preview(admin, "s", change, 1);
    var gateHeld = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var workers = Executors.newFixedThreadPool(2);
    try {
      var governing =
          workers.submit(
              () ->
                  db.governance(
                      c -> {
                        governance.submit(admin, "s", preview.getToken());
                        gateHeld.countDown();
                        await(release);
                        return null;
                      }));
      assertTrue(gateHeld.await(10, TimeUnit.SECONDS));
      var business =
          workers.submit(
              () -> {
                fails(
                    403,
                    () -> trading.create(subject(1, "MEMBER"), 1, 1, UUID.randomUUID().toString()));
                return null;
              });
      release.countDown();
      governing.get(15, TimeUnit.SECONDS);
      business.get(15, TimeUnit.SECONDS);
      assertEquals(0, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=1"));
    } finally {
      release.countDown();
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void businessBeforeGovernanceRetainsItsCommittedOrder() throws Exception {
    var state = db.read(c -> PolicyState.load(c));
    var preview =
        governance.preview(
            admin,
            "s",
            role(
                "MEMBER",
                Set.of(),
                state.grants().stream()
                    .filter(
                        g -> g.role().equals("MEMBER") && g.permission() != Permission.ORDER_CREATE)
                    .toList()),
            1);
    var completed = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var workers = Executors.newFixedThreadPool(2);
    try {
      var business =
          workers.submit(
              () ->
                  db.transaction(
                      c -> {
                        long order =
                            trading.create(
                                subject(1, "MEMBER"), 1, 1, UUID.randomUUID().toString());
                        completed.countDown();
                        await(release);
                        return order;
                      }));
      assertTrue(completed.await(10, TimeUnit.SECONDS));
      var governing = workers.submit(() -> governance.submit(admin, "s", preview.getToken()));
      release.countDown();
      long order = business.get(15, TimeUnit.SECONDS);
      governing.get(15, TimeUnit.SECONDS);
      assertEquals("REQUESTED", orders.get(order, 1).status().name());
      fails(403, () -> trading.create(subject(1, "MEMBER"), 2, 1, UUID.randomUUID().toString()));
    } finally {
      release.countDown();
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void denialTraceStopsAtFirstRejectedRule() {
    var decision =
        db.read(
            c ->
                new AuthorizationEngine()
                    .decide(
                        PolicyState.actor(c, 1),
                        subject(1, "MEMBER"),
                        Permission.IAM,
                        AccessTarget.system()));
    assertFalse(decision.allowed());
    assertEquals(2, decision.trace().size());
    assertTrue(decision.trace().get(1).startsWith("拒绝："));
    assertTrue(decision.trace().stream().noneMatch(line -> line.contains("范围命中")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"bad", "", "SYSTEM", "all"})
  void invalidScopeNeverCreatesGovernanceRows(String scope) {
    fails(422, () -> new Grant("REVIEWER", Permission.REVIEW_READ, scope, ""));
    assertEquals(1, revision());
  }

  @Test
  void comparisonBudgetAcceptsExactBoundaryAndRejectsOneLessWithoutMutation() {
    // 13件商品及入口，两个相关账号分别比较两项审核权限。
    var exact = new GovernanceService(db, clock, 56);
    assertEquals(56, exact.preview(admin, "s", scopedReviewer("CAMPUS"), 1).getComparisons());
    var small = new GovernanceService(db, clock, 55);
    fails(422, () -> small.preview(admin, "s", scopedReviewer("CAMPUS"), 1));
    assertEquals(1, revision());
    assertEquals(
        2,
        count("SELECT COUNT(*) FROM auth_grant WHERE role_code='REVIEWER' AND scope_kind='ALL'"));
  }

  @Test
  void onlyFourRecentPreviewsPerOwnerRemainUsable() {
    List<PermissionPreview> values = new ArrayList<>();
    for (int index = 0; index < 5; index++) {
      values.add(governance.preview(admin, "s", scopedReviewer("CAMPUS"), 1));
      clock.advance(1);
    }
    fails(409, () -> governance.get(admin, "s", values.get(0).getToken()));
    for (int index = 1; index < 5; index++)
      assertSame(values.get(index), governance.get(admin, "s", values.get(index).getToken()));
    assertEquals(1, revision());
  }

  @Test
  void malformedRoleAndGrantBoundariesCannotReachPersistence() {
    fails(422, () -> new Grant("ADMIN", Permission.IAM, "OWN", ""));
    fails(422, () -> new Grant("READER", Permission.PERSONAL, "ITEM", "1"));
    fails(422, () -> new Grant("READER", Permission.ORDER_READ, "ITEM", "-1"));
    fails(422, () -> new Grant("READER", Permission.ORDER_READ, "ITEM", "9999999999999999999"));
    fails(422, () -> role("x", Set.of(), List.of()));
    fails(
        422,
        () ->
            new PolicyChange.RolePolicy(
                "VALID_ROLE", "名".repeat(49), true, Set.of(), Set.of(), List.of()));
    fails(422, () -> role("SELF_ROLE", Set.of("SELF_ROLE"), List.of()));
    var grant = new Grant("VALID_ROLE", Permission.ORDER_READ, "OWN", "");
    fails(422, () -> role("VALID_ROLE", Set.of(), List.of(grant, grant)));
    assertEquals(0, count("SELECT COUNT(*) FROM auth_role WHERE code='VALID_ROLE'"));
  }

  @Test
  void legacyDatabaseMigratesWithoutReplacingListingsOrAccountIdentity() throws Exception {
    Path file = directory.resolve("legacy-" + UUID.randomUUID());
    String schema;
    try (var input = SeedData.class.getResourceAsStream("/schema.sql")) {
      assertNotNull(input);
      schema =
          new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
              .split("-- 授权资料", 2)[0];
    }
    try (var legacy = new Database(file)) {
      legacy.read(
          c -> {
            org.h2.tools.RunScript.execute(c, new java.io.StringReader(schema));
            Sql.update(
                c,
                "INSERT INTO"
                    + " app_user(id,username,display_name,password_hash,avatar_color,campus,initial_role)"
                    + " VALUES(1,'legacy','原账号','test-hash','mint','虎溪校区','MEMBER'),(5,'legacyreview','原审核员','test-hash','blue','虎溪校区','REVIEWER'),(6,'legacyadmin','原管理员','test-hash','mint','虎溪校区','ADMIN')");
            Sql.update(
                c,
                "INSERT INTO"
                    + " listing(id,title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at)"
                    + " VALUES(1,'保留原商品','digital','虎溪校区','南门',23.50,23.50,'良好','','保留原描述','assets/images/keyboard.jpg',1,'AVAILABLE',CURRENT_TIMESTAMP)");
            return null;
          });
    }
    try (var migrated = new Database(file)) {
      SeedData.initialize(migrated, clock, true);
      var repository = new CatalogRepository(migrated);
      assertEquals("保留原商品", repository.get(1).title());
      assertEquals("23.5", repository.get(1).getPrice());
      assertEquals("原账号", repository.user(1).name());
      assertTrue(
          new AccessControl(migrated, clock).capabilities(subject(6, "ADMIN")).get("iam:manage"));
      assertEquals(Set.of("MEMBER"), new AccessControl(migrated, clock).assigned(1));
    }
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("测试同步超时");
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(error);
    }
  }

  private static final class MutableClock extends Clock {
    private final java.util.concurrent.atomic.AtomicReference<Instant> current =
        new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-11-01T10:00:00Z"));

    void advance(long seconds) {
      current.updateAndGet(value -> value.plusSeconds(seconds));
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(instant(), zone);
    }

    @Override
    public Instant instant() {
      return current.get();
    }
  }
}
