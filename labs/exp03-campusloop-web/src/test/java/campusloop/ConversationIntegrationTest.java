package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.*;
import campusloop.authorization.*;
import campusloop.persistence.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

// 真实数据库验证私密会话、序号、幂等、已读上界及权限与审计边界。
final class ConversationIntegrationTest {
  @TempDir static Path directory;
  private static Path baseline;
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC);
  private Database db;
  private ConversationService service;
  private ConversationRepository views;
  private final AccessSubject buyer = AccessSubject.assigned(1),
      seller = AccessSubject.assigned(2),
      other = AccessSubject.assigned(3),
      admin = AccessSubject.assigned(6),
      auditor = AccessSubject.assigned(8);

  @BeforeAll
  static void seed() throws Exception {
    baseline = directory.resolve("baseline");
    try (var db = new Database(baseline)) {
      SeedData.initialize(db, CLOCK, true);
    }
  }

  @BeforeEach
  void setup() throws Exception {
    Path file = directory.resolve(key());
    Files.copy(Path.of(baseline + ".mv.db"), Path.of(file + ".mv.db"));
    db = new Database(file);
    service = new ConversationService(db, CLOCK);
    views = new ConversationRepository(db);
  }

  @AfterEach
  void close() {
    db.close();
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private long open() {
    return service.open(buyer, 1, false, "你好，想了解一下商品成色。", key()).thread();
  }

  private long scalar(String sql, Object... args) {
    return db.read(
        c -> {
          try (var s = Sql.prepare(c, sql, args);
              var r = s.executeQuery()) {
            r.next();
            return r.getLong(1);
          }
        });
  }

  private void update(String sql, Object... args) {
    db.governance(
        c -> {
          Sql.update(c, sql, args);
          return null;
        });
  }

  private void fails(int status, org.junit.jupiter.api.function.Executable work) {
    assertEquals(status, assertThrows(BusinessException.class, work).getStatus());
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> messages(long id, AccessSubject actor, Long before) {
    return (List<Map<String, Object>>) views.thread(actor, id, before).get("messages");
  }

  @Test
  void initialMessageContextAndUnreadAreCommittedTogether() {
    long id = open();
    assertEquals(1, scalar("SELECT last_sequence FROM inquiry_thread WHERE id=?", id));
    assertEquals(1, scalar("SELECT COUNT(*) FROM inquiry_request"));
    assertEquals(1, views.unread(seller));
    assertEquals(0, views.unread(buyer));
    var detail = views.thread(buyer, id, null);
    assertEquals("微单相机与镜头套装", detail.get("title"));
    assertEquals("2680", detail.get("price"));
    assertEquals(1, messages(id, buyer, null).size());
    assertEquals(id, ((Number) views.context(buyer, 1, false).get("existing")).longValue());
  }

  @Test
  void firstDraftDoesNotCreateEmptyConversation() {
    var context = views.context(buyer, 1, false);
    assertEquals(0L, context.get("existing"));
    assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_thread"));
  }

  @Test
  void samePairReusesThreadButExplicitNewMessageAddsSequence() {
    long id = open();
    var next = service.open(buyer, 1, false, "请问包含收纳包吗？", key());
    assertEquals(id, next.thread());
    assertEquals(2, next.sequence());
    assertEquals(1, scalar("SELECT COUNT(*) FROM inquiry_thread"));
  }

  @Test
  void differentBuyersHaveDifferentPrivateThreads() {
    long first = open();
    var second = service.open(other, 1, false, "我也想了解一下。", key());
    assertNotEquals(first, second.thread());
    fails(404, () -> views.thread(other, first, null));
    fails(404, () -> service.send(buyer, second.thread(), "越权", key()));
  }

  @Test
  void ownerCannotCreateSelfConversation() {
    fails(409, () -> service.open(seller, 1, false, "自己的商品", key()));
  }

  @Test
  void auditAndAdminGrantsDoNotExposePrivateBodies() {
    long id = open();
    update("INSERT INTO auth_grant VALUES('AUDITOR','chat:read','ALL','')");
    update("INSERT INTO auth_grant VALUES('AUDITOR','chat:send','ALL','')");
    for (var actor : List.of(admin, auditor)) {
      fails(403, () -> views.thread(actor, id, null));
      fails(403, () -> views.updates(actor, id, 0, 1, "", false));
      fails(403, () -> service.send(actor, id, "越权消息", key()));
      fails(403, () -> views.list(actor, 1, "", false));
    }
    for (var actor : List.of(other)) {
      fails(404, () -> views.thread(actor, id, null));
      fails(404, () -> views.updates(actor, id, 0, 1, "", false));
      fails(404, () -> service.send(actor, id, "越权消息", key()));
      assertEquals(0L, views.list(actor, 1, "", false).get("total"));
    }
  }

  @Test
  void openAndSendKeysAreBoundToOperationAndContent() {
    String key = key();
    var first = service.open(buyer, 1, false, "你好", key);
    assertEquals(first, service.open(buyer, 1, false, "你好", key));
    fails(409, () -> service.open(buyer, 1, false, "改写内容", key));
    fails(409, () -> service.open(buyer, 2, false, "你好", key));
    fails(409, () -> service.send(buyer, first.thread(), "你好", key));
    String sendKey = key();
    var sent = service.send(seller, first.thread(), "你好，包含收纳包。", sendKey);
    assertEquals(sent, service.send(seller, first.thread(), "你好，包含收纳包。", sendKey));
    assertEquals(2, scalar("SELECT COUNT(*) FROM inquiry_message"));
  }

  @Test
  void eightConcurrentSameKeyRequestsCreateOneThreadAndOneMessage() throws Exception {
    var executor = Executors.newFixedThreadPool(8);
    var go = new CountDownLatch(1);
    String key = key();
    List<Future<ConversationService.Receipt>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < 8; i++)
        futures.add(
            executor.submit(
                () -> {
                  go.await();
                  return service.open(buyer, 1, false, "并发首条消息", key);
                }));
      go.countDown();
      Set<ConversationService.Receipt> result = new HashSet<>();
      for (var future : futures) result.add(future.get(10, TimeUnit.SECONDS));
      assertEquals(1, result.size());
      assertEquals(1, scalar("SELECT COUNT(*) FROM inquiry_thread"));
      assertEquals(1, scalar("SELECT COUNT(*) FROM inquiry_message"));
      assertEquals(1, scalar("SELECT COUNT(*) FROM inquiry_request"));
    } finally {
      go.countDown();
      executor.shutdownNow();
    }
  }

  @Test
  void concurrentParticipantsHaveContiguousUniqueSequence() throws Exception {
    long id = open();
    var executor = Executors.newFixedThreadPool(8);
    var go = new CountDownLatch(1);
    List<Future<ConversationService.Receipt>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < 8; i++) {
        var actor = i % 2 == 0 ? buyer : seller;
        int index = i;
        futures.add(
            executor.submit(
                () -> {
                  go.await();
                  return service.send(actor, id, "消息" + index, key());
                }));
      }
      go.countDown();
      Set<Long> numbers = new TreeSet<>();
      for (var future : futures) numbers.add(future.get(10, TimeUnit.SECONDS).sequence());
      assertEquals(new TreeSet<>(List.of(2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L)), numbers);
      assertEquals(9, scalar("SELECT last_sequence FROM inquiry_thread WHERE id=?", id));
      assertEquals(9, scalar("SELECT COUNT(*) FROM inquiry_message WHERE thread_id=?", id));
    } finally {
      go.countDown();
      executor.shutdownNow();
    }
  }

  @Test
  void readMarkersAreIndependentMonotonicAndClamped() {
    long id = open();
    service.send(seller, id, "可以当面检查。", key());
    assertEquals(1, views.unread(buyer));
    assertEquals(1, views.unread(seller));
    assertEquals(1, service.read(buyer, id, 1));
    assertEquals(1, views.unread(buyer));
    assertEquals(2, service.read(buyer, id, Long.MAX_VALUE));
    assertEquals(0, views.unread(buyer));
    assertEquals(1, views.unread(seller));
    assertEquals(2, service.read(buyer, id, 1));
    assertTrue((Boolean) messages(id, seller, null).get(1).get("read"));
    service.read(seller, id, 2);
    assertEquals(0, views.unread(seller));
    fails(400, () -> service.read(buyer, id, -1));
  }

  @Test
  void incomingAfterDisplayedUpperBoundRemainsUnread() {
    long id = open();
    long shown = ((Number) views.thread(seller, id, null).get("through")).longValue();
    service.send(buyer, id, "刚补充的一条消息", key());
    service.read(seller, id, shown);
    assertEquals(1, views.unread(seller));
    assertEquals(1, scalar("SELECT seller_read_sequence FROM inquiry_thread WHERE id=?", id));
  }

  @Test
  void historyAndDeltaUseSequenceCursorWithoutLosingMessages() {
    long id = open();
    for (int i = 0; i < 64; i++) service.send(i % 2 == 0 ? seller : buyer, id, "历史消息" + i, key());
    var latest = messages(id, buyer, null);
    assertEquals(30, latest.size());
    assertEquals(36L, latest.get(0).get("sequence"));
    assertEquals(65L, latest.get(29).get("sequence"));
    var older = messages(id, buyer, 36L);
    assertEquals(30, older.size());
    assertEquals(6L, older.get(0).get("sequence"));
    assertEquals(35L, older.get(29).get("sequence"));
    var first = messages(id, buyer, 6L);
    assertEquals(5, first.size());
    assertEquals(1L, first.get(0).get("sequence"));
    var delta = views.updates(buyer, id, 10, 1, "", false);
    assertTrue((Boolean) delta.get("more"));
    assertEquals(65L, delta.get("lastSequence"));
    @SuppressWarnings("unchecked")
    var changed = (List<Map<String, Object>>) delta.get("messages");
    assertEquals(30, changed.size());
    assertEquals(11L, changed.get(0).get("sequence"));
    assertEquals(40L, changed.get(29).get("sequence"));
    fails(400, () -> views.updates(buyer, id, 66, 1, "", false));
    fails(400, () -> views.thread(buyer, id, 0L));
  }

  @Test
  void freezePausesNewListingContactsButExistingAndOrderContactsContinue() {
    long id = open();
    update("UPDATE app_user SET frozen=TRUE WHERE id=1");
    service.send(buyer, id, "已有会话继续联系", key());
    fails(409, () -> service.open(buyer, 2, false, "新商品咨询", key()));
    update("UPDATE app_user SET frozen=FALSE WHERE id=1");
    long order = new OrderService(db, CLOCK).create(1, 2, 1, key());
    update("UPDATE app_user SET frozen=TRUE WHERE id=1");
    var receipt = service.open(buyer, order, true, "订单交接咨询", key());
    assertNotEquals(id, receipt.thread());
  }

  @Test
  void disabledCounterpartKeepsHistoryAndStopsNewMessages() {
    long id = open();
    update("UPDATE app_user SET enabled=FALSE WHERE id=2");
    assertEquals(1, messages(id, buyer, null).size());
    assertEquals(false, views.thread(buyer, id, null).get("canSend"));
    fails(409, () -> service.send(buyer, id, "暂时发送", key()));
  }

  @Test
  void revokedSendBecomesReadonlyAndRevokedReadStopsMetadata() {
    long id = open();
    update("DELETE FROM auth_grant WHERE role_code='MEMBER' AND permission_code='chat:send'");
    assertEquals(false, views.thread(buyer, id, null).get("canSend"));
    fails(403, () -> service.send(buyer, id, "已撤权", key()));
    update("DELETE FROM auth_grant WHERE role_code='MEMBER' AND permission_code='chat:read'");
    fails(403, () -> views.thread(buyer, id, null));
    fails(403, () -> views.list(buyer, 1, "", false));
    assertEquals(0, views.unread(buyer));
  }

  @Test
  void emptyRoleActivationCannotReadOrSend() {
    long id = open();
    var empty = AccessSubject.session(1, Set.of(), key());
    fails(403, () -> views.thread(empty, id, null));
    fails(403, () -> service.send(empty, id, "未激活", key()));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "\n\t"})
  void blankMessagesDoNotCreateThreads(String body) {
    fails(422, () -> service.open(buyer, 1, false, body, key()));
    assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_thread"));
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 1000, 1001})
  void messageLengthBoundary(int length) {
    String body = "字".repeat(length);
    if (length <= 1000) {
      var result = service.open(buyer, 1, false, body, key());
      assertEquals(body, messages(result.thread(), buyer, null).get(0).get("body"));
    } else {
      fails(422, () -> service.open(buyer, 1, false, body, key()));
      assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_thread"));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"bad", "bad key with spaces 00000000", "../012345678901234567890"})
  void invalidKeysDoNotWrite(String invalid) {
    fails(400, () -> service.open(buyer, 1, false, "你好", invalid));
    assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_thread"));
  }

  @Test
  void specialTextIsStoredLiterallyAndAuditOmitsBody() {
    String secret = "私人正文：<script>alert(\"x\")</script>\n中文与表情🌱";
    long id = service.open(buyer, 1, false, secret, key()).thread();
    assertEquals(secret, messages(id, seller, null).get(0).get("body"));
    assertEquals(
        0,
        scalar(
            "SELECT COUNT(*) FROM auth_audit WHERE summary LIKE ? OR evidence LIKE ?",
            "%私人正文%",
            "%私人正文%"));
  }

  @Test
  void auditFailureRollsBackThreadMessageSequenceAndNonce() {
    update("ALTER TABLE auth_audit ADD CONSTRAINT reject_chat CHECK(action NOT LIKE 'chat:%')");
    assertThrows(IllegalStateException.class, () -> open());
    assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_thread"));
    assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_message"));
    assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_request"));
  }

  @Test
  void sendAuditFailureKeepsPreviousSequence() {
    long id = open();
    update("ALTER TABLE auth_audit ADD CONSTRAINT reject_chat_send CHECK(action<>'chat:send')");
    String key = key();
    assertThrows(IllegalStateException.class, () -> service.send(seller, id, "这条应回滚", key));
    assertEquals(1, scalar("SELECT last_sequence FROM inquiry_thread WHERE id=?", id));
    assertEquals(1, scalar("SELECT COUNT(*) FROM inquiry_message WHERE thread_id=?", id));
    assertEquals(0, scalar("SELECT COUNT(*) FROM inquiry_request WHERE request_key=?", key));
  }

  @Test
  void orderSourceRequiresRealParticipantEvenForAuditor() {
    long order = new OrderService(db, CLOCK).create(1, 1, 1, key());
    fails(403, () -> service.open(auditor, order, true, "旁观者试发", key()));
    var first = service.open(seller, order, true, "交接时可以现场试用。", key());
    assertEquals(first.thread(), service.open(buyer, order, true, "好的。", key()).thread());
    assertEquals(order, views.thread(buyer, first.thread(), null).get("orderId"));
  }

  @Test
  void unavailableListingHasNoNewThreadButExistingContextSurvives() {
    long id = open();
    new ListingService(db, CLOCK).withdraw(seller, 1, 1);
    service.send(buyer, id, "下架后继续沟通", key());
    assertEquals(id, views.context(buyer, 1, false).get("existing"));
    fails(404, () -> service.open(other, 1, false, "新会话", key()));
  }

  @Test
  void unreadFilterAndLiteralSearchAreActorBound() {
    update("UPDATE listing SET title='百分号%_商品' WHERE id=1");
    long id = open();
    assertEquals(1L, views.list(seller, 1, "%_", true).get("total"));
    assertEquals(0L, views.list(buyer, 1, "%_", true).get("total"));
    service.read(seller, id, 1);
    assertEquals(0L, views.list(seller, 1, "%_", true).get("total"));
    fails(400, () -> views.list(buyer, 0, "", false));
    fails(400, () -> views.list(buyer, 1, "x".repeat(81), false));
  }

  @Test
  void deletingMultipleThreadsOnlyClearsOwnHistoryAndPreservesLaterMessages() {
    long first = open();
    long second = service.open(buyer, 2, false, "另一件商品的咨询", key()).thread();
    var selected = Map.of(first, 1L, second, 1L);
    service.delete(buyer, selected);
    assertEquals(0L, views.list(buyer, 1, "", false).get("total"));
    assertEquals(1, messages(first, seller, null).size());

    service.send(seller, first, "删除后收到的新消息", key());
    service.delete(buyer, selected);
    assertEquals(1L, views.list(buyer, 1, "", true).get("total"));
    assertEquals(1, views.unread(buyer));
    assertEquals(1, views.unread(seller));
    assertEquals(
        List.of("删除后收到的新消息"),
        messages(first, buyer, null).stream().map(row -> row.get("body")).toList());
    assertTrue(messages(first, buyer, 2L).isEmpty());
    assertEquals(false, views.thread(buyer, first, null).get("hasOlder"));
    assertEquals(1, ((List<?>) views.updates(buyer, first, 0, 1, "", false).get("messages")).size());
  }

  @Test
  void invalidOrForeignSelectionRollsBackAnOtherwiseValidDeletion() {
    long own = open();
    long foreign = service.open(other, 1, false, "他人的会话", key()).thread();
    fails(400, () -> service.delete(buyer, Map.of()));
    fails(409, () -> service.delete(buyer, Map.of(own, 2L)));
    fails(404, () -> service.delete(buyer, Map.of(own, 1L, foreign, 1L)));
    assertEquals(1L, views.list(buyer, 1, "", false).get("total"));
    assertEquals(1, messages(own, buyer, null).size());
    assertEquals(0, scalar("SELECT COUNT(*) FROM auth_audit WHERE action='chat:delete'"));
  }

  @Test
  void consistencyFindsMissingSequenceAndUnrelatedSender() {
    long id = open();
    service.send(seller, id, "第二条", key());
    service.send(buyer, id, "第三条", key());
    assertTrue(
        db
            .snapshot(
                c ->
                    new campusloop.reliability.ConsistencyChecks()
                        .inspect(c, LocalDateTime.now(CLOCK)))
            .stream()
            .allMatch(f -> f.affected() == 0));
    update("DELETE FROM inquiry_request WHERE thread_id=? AND sequence_no=2", id);
    update("DELETE FROM inquiry_message WHERE thread_id=? AND sequence_no=2", id);
    update("UPDATE inquiry_message SET sender_id=3 WHERE thread_id=? AND sequence_no=3", id);
    var findings =
        db.snapshot(
            c ->
                new campusloop.reliability.ConsistencyChecks()
                    .inspect(c, LocalDateTime.now(CLOCK)));
    assertEquals(
        1,
        findings.stream()
            .filter(f -> f.code().equals("conversation-sequence"))
            .findFirst()
            .orElseThrow()
            .affected());
    assertEquals(
        1,
        findings.stream()
            .filter(f -> f.code().equals("conversation-context"))
            .findFirst()
            .orElseThrow()
            .affected());
  }

  @Test
  @SuppressWarnings("unchecked")
  void contactPreviewKeepsWholeSupplementaryCharacters() {
    service.open(buyer, 1, false, "🌱".repeat(90), key());
    var cards = (List<Map<String, Object>>) views.list(seller, 1, "", false).get("items");
    assertEquals("🌱".repeat(80) + "…", cards.get(0).get("preview"));
  }
}
