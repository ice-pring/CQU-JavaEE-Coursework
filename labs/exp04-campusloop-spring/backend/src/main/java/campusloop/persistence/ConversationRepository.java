package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.application.ConversationService.Attachment;
import campusloop.authorization.*;
import java.sql.*;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

// 联系人、消息与未读从数据库快照投影；列表和正文始终带参与人条件。
public final class ConversationRepository {
  public static final int PAGE_SIZE = 20, MESSAGE_SIZE = 30;
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");
  private static final Duration DRAFT_LIFETIME = Duration.ofMinutes(1);
  private final Database database;
  private final Clock clock;

  public ConversationRepository(Database database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  public Map<String, Object> list(
      AccessSubject subject, int page, String query, boolean unreadOnly) {
    validate(page, query);
    return database.snapshot(
        c -> {
          ConversationStore.authorize(c, subject, false);
          return list(c, subject, page, query, unreadOnly);
        });
  }

  private static Map<String, Object> list(
      Connection c, AccessSubject subject, int page, String query, boolean unreadOnly)
      throws SQLException {
    long actor = subject.userId();
    List<Object> args = new ArrayList<>(List.of(actor, actor));
    String where =
        " WHERE ((t.buyer_id=? AND t.last_sequence>t.buyer_deleted_sequence)"
            + " OR (t.seller_id=? AND t.last_sequence>t.seller_deleted_sequence))";
    if (!query.isBlank()) {
      where += " AND LOWER(t.context_title) LIKE ? ESCAPE '!'";
      args.add(
          "%"
              + query
                  .toLowerCase(Locale.ROOT)
                  .replace("!", "!!")
                  .replace("%", "!%")
                  .replace("_", "!_")
              + "%");
    }
    // 未读消息来自对方，序号要同时超过本人已读和删除的边界。
    if (unreadOnly) {
      where +=
          " AND EXISTS(SELECT 1 FROM inquiry_message m WHERE m.thread_id=t.id AND m.sender_id<>?"
              + " AND m.sequence_no>CASE WHEN t.buyer_id=?"
              + " THEN GREATEST(t.buyer_read_sequence,t.buyer_deleted_sequence)"
              + " ELSE GREATEST(t.seller_read_sequence,t.seller_deleted_sequence) END"
              + " AND NOT EXISTS(SELECT 1 FROM inquiry_retraction r"
              + " WHERE r.thread_id=m.thread_id AND r.sequence_no=m.sequence_no))";
      args.add(actor);
      args.add(actor);
    }
    long total = scalar(c, "SELECT COUNT(*) FROM inquiry_thread t" + where, args.toArray());
    int pages = (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE),
        current = Math.min(page, pages);
    List<Object> params = new ArrayList<>(args);
    params.add(PAGE_SIZE);
    params.add((current - 1) * PAGE_SIZE);
    List<Map<String, Object>> contacts = new ArrayList<>();
    try (var s =
            Sql.prepare(
                c,
                "SELECT t.id FROM inquiry_thread t"
                    + where
                    + " ORDER BY t.updated_at DESC,t.id DESC LIMIT ? OFFSET ?",
                params.toArray());
        var rows = s.executeQuery()) {
      while (rows.next())
        contacts.add(card(c, subject, ConversationStore.get(c, rows.getLong(1), false)));
    }
    return Map.of(
        "items",
        List.copyOf(contacts),
        "total",
        total,
        "page",
        current,
        "pages",
        pages,
        "unread",
        unread(c, actor));
  }

  // 读取会话先验证参与关系，并应用当前用户的历史删除边界。
  public Map<String, Object> thread(AccessSubject subject, long id, Long before) {
    if (before != null && before < 1) throw new BusinessException(400, "历史消息位置无效。");
    return database.snapshot(
        c -> {
          var authorization = ConversationStore.authorize(c, subject, false);
          var thread = ConversationStore.get(c, id, false);
          ConversationStore.participant(thread, subject.userId());
          Map<String, Object> view = new LinkedHashMap<>(card(c, subject, thread));
          List<Map<String, Object>> messages =
              messages(c, subject, thread, before == null ? 0 : before, false);
          long first =
              messages.isEmpty() ? 0 : ((Number) messages.get(0).get("sequence")).longValue();
          long last =
              messages.isEmpty()
                  ? 0
                  : ((Number) messages.get(messages.size() - 1).get("sequence")).longValue();
          view.put("messages", messages);
          view.put("first", first);
          view.put("through", last);
          view.put("lastSequence", thread.lastSequence());
          view.put("deletedThrough", thread.deletedSequence(subject.userId()));
          view.put("hasOlder", first > thread.deletedSequence(subject.userId()) + 1);
          view.put("history", before != null);
          view.put("counterpartRead", thread.counterpartRead(subject.userId()));
          var peer = CatalogRepository.user(c, thread.counterpart(subject.userId()));
          boolean send =
              AccessControl.allows(
                      authorization.policy(),
                      subject,
                      Permission.CONVERSATION_SEND,
                      AccessTarget.user(authorization.policy().users().get(subject.userId())))
                  && peer.enabled();
          view.put("canSend", send);
          view.put("sendReason", peer.enabled() ? "当前角色可查看咨询，发送需要对应权限。" : "对方账号已停用，历史记录继续保留。");
          view.put("contextVersion", thread.contentVersion());
          view.put("campus", thread.campus());
          view.put("created", thread.createdAt().format(TIME));
          view.put("orderId", relatedOrder(c, subject, thread));
          view.put(
              "listingVisible",
              AccessControl.listingVisible(
                  c, subject, CatalogRepository.get(c, thread.listing(), false)));
          return view;
        });
  }

  // 打开草稿只读取上下文；首条消息提交后才建立会话。
  public Map<String, Object> context(AccessSubject subject, long sourceId, boolean fromOrder) {
    return database.snapshot(
        c -> {
          ConversationStore.authorize(c, subject, false);
          var source = ConversationStore.source(c, subject, sourceId, fromOrder, false);
          if (source.existing() != 0) return Map.of("existing", source.existing());
          ConversationStore.authorize(c, subject, true);
          var peer = CatalogRepository.user(c, source.counterpart(subject.userId()));
          if (!peer.enabled()) throw new BusinessException(409, "对方账号已停用，暂时无法建立咨询。");
          Map<String, Object> view = new LinkedHashMap<>();
          view.put("existing", 0L);
          view.put("sourceId", sourceId);
          view.put("source", fromOrder ? "order" : "listing");
          view.put("listing", source.listing());
          view.put("title", source.title());
          view.put("image", source.image());
          view.put("price", source.price().stripTrailingZeros().toPlainString());
          view.put("version", source.contentVersion());
          view.put("campus", source.campus());
          view.put("peerId", peer.id());
          view.put("peerName", peer.name());
          view.put("peerInitial", peer.getInitial());
          view.put("peerColor", peer.color());
          return view;
        });
  }

  // 使用消息和变更游标合并新增、已读和撤回，按当前访问范围回传。
  public Map<String, Object> updates(
      AccessSubject subject, long id, long after, int page, String query, boolean unreadOnly) {
    if (after < 0) throw new BusinessException(400, "消息更新位置无效。");
    validate(page, query);
    return database.snapshot(
        c -> {
          var authorization = ConversationStore.authorize(c, subject, false);
          Map<String, Object> result = new LinkedHashMap<>();
          var inbox = list(c, subject, page, query, unreadOnly);
          result.put("contacts", inbox.get("items"));
          result.put("total", inbox.get("total"));
          result.put("unread", inbox.get("unread"));
          result.put("page", inbox.get("page"));
          result.put("pages", inbox.get("pages"));
          long notifications =
              AccessControl.allows(
                      authorization.policy(),
                      subject,
                      Permission.PERSONAL,
                      AccessTarget.user(authorization.policy().users().get(subject.userId())))
                  ? scalar(
                      c,
                      "SELECT COUNT(*) FROM user_message WHERE user_id=? AND is_read=FALSE",
                      subject.userId())
                  : 0;
          result.put("globalUnread", ((Number) inbox.get("unread")).longValue() + notifications);
          if (id == 0) {
            result.put("messages", List.of());
            return result;
          }
          var thread = ConversationStore.get(c, id, false);
          ConversationStore.participant(thread, subject.userId());
          if (after > thread.lastSequence()) throw new BusinessException(400, "消息位置已变化，请刷新后查看。");
          var messages = messages(c, subject, thread, after, true);
          result.put("messages", messages);
          // 把删除位置传给客户端，其他标签页打开的会话也能同步清理旧消息。
          long deleted = thread.deletedSequence(subject.userId());
          result.put("deletedThrough", deleted);
          long last =
              messages.isEmpty()
                  ? Math.max(after, deleted)
                  : ((Number) messages.get(messages.size() - 1).get("sequence")).longValue();
          result.put("more", last < thread.lastSequence());
          result.put("lastSequence", thread.lastSequence());
          result.put("counterpartRead", thread.counterpartRead(subject.userId()));
          boolean enabled =
              CatalogRepository.user(c, thread.counterpart(subject.userId())).enabled();
          result.put(
              "canSend",
              enabled
                  && AccessControl.allows(
                      authorization.policy(),
                      subject,
                      Permission.CONVERSATION_SEND,
                      AccessTarget.user(authorization.policy().users().get(subject.userId()))));
          result.put("sendReason", enabled ? "当前角色可查看咨询，发送需要对应权限。" : "对方账号已停用，历史记录继续保留。");
          return result;
        });
  }

  public Map<String, Object> changes(AccessSubject subject, long id, long after) {
    if (after < 0) throw new BusinessException(400, "消息更新位置无效。");
    return database.snapshot(c -> {
      var authorization = ConversationStore.authorize(c, subject, false);
      var thread = ConversationStore.get(c, id, false);
      ConversationStore.participant(thread, subject.userId());
      if (after > thread.lastSequence()) throw new BusinessException(400, "消息位置已变化，请刷新后查看。");
      var items = messages(c, subject, thread, after, true);
      long deleted = thread.deletedSequence(subject.userId());
      long cursor = items.isEmpty() ? Math.max(after, deleted)
          : ((Number) items.get(items.size() - 1).get("sequence")).longValue();
      // 撤回沿用原消息序号，因此还要同步游标之前、前端可能已缓存的撤回记录。
      var retracted = new ArrayList<Long>();
      var editableRetractions = new LinkedHashMap<Long, Long>();
      var now = LocalDateTime.now(clock);
      try (var statement = Sql.prepare(c, """
          SELECT r.sequence_no,m.sender_id=? AND r.editable_body IS NOT NULL AS editable,r.retracted_at
          FROM inquiry_retraction r JOIN inquiry_message m
            ON m.thread_id=r.thread_id AND m.sequence_no=r.sequence_no
          WHERE r.thread_id=? AND r.sequence_no>? AND r.sequence_no<=?
          """, subject.userId(), id, deleted, after); var rows = statement.executeQuery()) {
        while (rows.next()) {
          long sequence = rows.getLong(1);
          retracted.add(sequence);
          if (rows.getBoolean(2)) {
            long remaining = editMillis(now, rows.getObject(3, LocalDateTime.class));
            if (remaining > 0) editableRetractions.put(sequence, remaining);
          }
        }
      }
      boolean enabled = CatalogRepository.user(c, thread.counterpart(subject.userId())).enabled();
      boolean canSend = enabled && AccessControl.allows(authorization.policy(), subject,
          Permission.CONVERSATION_SEND, AccessTarget.user(authorization.policy().users().get(subject.userId())));
      return Map.of("messages", items, "deletedThrough", deleted, "cursor", cursor,
          "more", cursor < thread.lastSequence(), "counterpartRead", thread.counterpartRead(subject.userId()),
          "retracted", retracted, "editableRetractions", editableRetractions, "canSend", canSend,
          "sendReason", enabled ? "当前角色可查看咨询，发送需要对应权限。" : "对方账号已停用，历史记录继续保留。",
          "orderId", relatedOrder(c, subject, thread));
    });
  }

  // 重编原文独立查询，并同时受作者身份、本人删除边界和一分钟时限约束。
  // 临时稿只给撤回文字的发送者，且受重编时限限制。
  public String retractedDraft(AccessSubject subject, long id, long sequence) {
    return database.snapshot(c -> {
      ConversationStore.authorize(c, subject, false);
      var thread = ConversationStore.get(c, id, false);
      ConversationStore.participant(thread, subject.userId());
      if (sequence > thread.deletedSequence(subject.userId())) {
        try (var statement = Sql.prepare(c, """
            SELECT r.editable_body FROM inquiry_retraction r JOIN inquiry_message m
              ON m.thread_id=r.thread_id AND m.sequence_no=r.sequence_no
            WHERE r.thread_id=? AND r.sequence_no=? AND m.sender_id=? AND r.editable_body IS NOT NULL
              AND r.retracted_at>?
            """, id, sequence, subject.userId(), LocalDateTime.now(clock).minus(DRAFT_LIFETIME));
            var rows = statement.executeQuery()) {
          if (rows.next()) return rows.getString(1);
        }
      }
      throw new BusinessException(404, "找不到可重新编辑的消息。");
    });
  }

  public void clearExpiredDrafts() {
    database.transaction(c -> Sql.update(c, """
        UPDATE inquiry_retraction SET editable_body=NULL WHERE editable_body IS NOT NULL AND retracted_at<=?
        """, LocalDateTime.now(clock).minus(DRAFT_LIFETIME)));
  }

  private static long editMillis(LocalDateTime now, LocalDateTime retractedAt) {
    return Duration.between(now, retractedAt.plus(DRAFT_LIFETIME)).toMillis();
  }

  // 会话允许阅读后还要检查目标附件是否仍可见，再返回二进制内容。
  public Attachment attachment(AccessSubject subject, long id, long sequence) {
    return database.snapshot(c -> {
      ConversationStore.authorize(c, subject, false);
      var thread = ConversationStore.get(c, id, false);
      ConversationStore.participant(thread, subject.userId());
      if (sequence > thread.deletedSequence(subject.userId())) {
        try (var statement = Sql.prepare(c, """
            SELECT content_type,content FROM inquiry_attachment WHERE thread_id=? AND sequence_no=?
            """, id, sequence); var rows = statement.executeQuery()) {
          if (rows.next()) return new Attachment(rows.getString(1), rows.getBytes(2));
        }
      }
      throw new BusinessException(404, "这份附件暂时找不到了。");
    });
  }

  public long unread(AccessSubject subject) {
    return database.snapshot(
        c -> {
          var policy = PolicyState.actor(c, subject.userId());
          var user = policy.users().get(subject.userId());
          return user != null
                  && AccessControl.allows(
                      policy, subject, Permission.CONVERSATION_READ, AccessTarget.user(user))
              ? unread(c, subject.userId())
              : 0L;
        });
  }

  // 导航红点合并私聊和业务通知，各自检查对应的读取权限。
  public boolean hasUnread(AccessSubject subject) {
    return database.snapshot(c -> {
      long account = subject.userId();
      var policy = PolicyState.actor(c, account);
      var user = policy.users().get(account);
      if (user == null) return false;
      var target = AccessTarget.user(user);
      if (AccessControl.allows(policy, subject, Permission.CONVERSATION_READ, target) && unread(c, account) > 0)
        return true;
      return AccessControl.allows(policy, subject, Permission.PERSONAL, target)
          && scalar(c, "SELECT COUNT(*) FROM user_message WHERE user_id=? AND is_read=FALSE", account) > 0;
    });
  }

  public static long unread(Connection c, long actor) throws SQLException {
    return scalar(
        c,
        "SELECT COUNT(*) FROM inquiry_message m JOIN inquiry_thread t ON t.id=m.thread_id"
            + " LEFT JOIN inquiry_retraction r ON r.thread_id=m.thread_id AND r.sequence_no=m.sequence_no"
            + " WHERE r.sequence_no IS NULL AND m.sender_id<>? AND ((t.buyer_id=? AND"
            + " m.sequence_no>GREATEST(t.buyer_read_sequence,t.buyer_deleted_sequence)) OR"
            + " (t.seller_id=? AND"
            + " m.sequence_no>GREATEST(t.seller_read_sequence,t.seller_deleted_sequence)))",
        actor,
        actor,
        actor);
  }

  private static Map<String, Object> card(
      Connection c, AccessSubject subject, ConversationStore.ThreadRow thread) throws SQLException {
    long actor = subject.userId();
    ConversationStore.participant(thread, actor);
    var peer = CatalogRepository.user(c, thread.counterpart(actor));
    Map<String, Object> card = new LinkedHashMap<>();
    card.put("id", thread.id());
    card.put("listing", thread.listing());
    card.put("title", thread.title());
    card.put("image", thread.image());
    card.put("price", thread.price().stripTrailingZeros().toPlainString());
    card.put("peerId", peer.id());
    card.put("peerName", peer.name());
    card.put("peerInitial", peer.getInitial());
    card.put("peerColor", peer.color());
    card.put("peerEnabled", peer.enabled());
    card.put("time", thread.updatedAt().format(TIME));
    card.put("lastSequence", thread.lastSequence());
    card.put(
        "unread",
        scalar(
            c,
            """
            SELECT COUNT(*) FROM inquiry_message m LEFT JOIN inquiry_retraction r
              ON r.thread_id=m.thread_id AND r.sequence_no=m.sequence_no
            WHERE m.thread_id=? AND m.sender_id<>? AND m.sequence_no>? AND r.sequence_no IS NULL
            """,
            thread.id(),
            actor,
            thread.unreadAfter(actor)));
    String preview = "";
    if (thread.lastSequence() > thread.deletedSequence(actor)) {
      try (var s =
              Sql.prepare(
                  c,
                  """
                  SELECT CASE WHEN r.sequence_no IS NULL THEN m.body ELSE '[消息已撤回]' END
                  FROM inquiry_message m LEFT JOIN inquiry_retraction r
                    ON r.thread_id=m.thread_id AND r.sequence_no=m.sequence_no
                  WHERE m.thread_id=? AND m.sequence_no=?
                  """,
                  thread.id(),
                  thread.lastSequence());
          var rows = s.executeQuery()) {
        if (rows.next()) preview = rows.getString(1);
      }
    }
    if (preview.codePointCount(0, preview.length()) > 80)
      preview = preview.substring(0, preview.offsetByCodePoints(0, 80)) + "…";
    card.put("preview", preview);
    return card;
  }

  private List<Map<String, Object>> messages(
      Connection c,
      AccessSubject subject,
      ConversationStore.ThreadRow thread,
      long cursor,
      boolean after)
      throws SQLException {
    List<Object> args = new ArrayList<>();
    args.add(thread.id());
    // 历史翻页和增量拉取共用本人删除边界，无法通过旧链接翻回已清理的消息。
    String where = " WHERE m.thread_id=? AND m.sequence_no>?";
    args.add(thread.deletedSequence(subject.userId()));
    if (after || cursor > 0) {
      where += " AND m.sequence_no" + (after ? ">?" : "<?");
      args.add(cursor);
    }
    List<Map<String, Object>> result = new ArrayList<>();
    var now = LocalDateTime.now(clock);
    try (var s =
            Sql.prepare(
                c,
                """
                SELECT m.*,u.display_name,u.avatar_color,a.content_type,r.retracted_at,
                       r.editable_body IS NOT NULL AS has_draft
                FROM inquiry_message m JOIN app_user u ON u.id=m.sender_id
                LEFT JOIN inquiry_attachment a ON a.thread_id=m.thread_id AND a.sequence_no=m.sequence_no
                LEFT JOIN inquiry_retraction r ON r.thread_id=m.thread_id AND r.sequence_no=m.sequence_no
                """
                    + where
                    + " ORDER BY m.sequence_no "
                    + (after ? "ASC" : "DESC")
                    + " LIMIT "
                    + MESSAGE_SIZE,
                args.toArray());
        var rows = s.executeQuery()) {
      while (rows.next()) {
        long sequence = rows.getLong("sequence_no");
        boolean own = rows.getLong("sender_id") == subject.userId();
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("sequence", sequence);
        message.put("sender", rows.getLong("sender_id"));
        message.put("name", rows.getString("display_name"));
        message.put("color", rows.getString("avatar_color"));
        message.put("body", rows.getString("body"));
        var sent = rows.getObject("created_at", LocalDateTime.class);
        message.put("time", sent.format(TIME));
        boolean retracted = rows.getObject("retracted_at") != null;
        message.put("retracted", retracted);
        if (own && retracted && rows.getBoolean("has_draft")) {
          long remaining = editMillis(now, rows.getObject("retracted_at", LocalDateTime.class));
          if (remaining > 0) message.put("editMillis", remaining);
        }
        message.put("retractMillis", own && !retracted ? Math.max(0,
            Duration.between(now, sent.plusMinutes(2)).toMillis()) : 0);
        String contentType = rows.getString("content_type");
        if (contentType != null && !retracted) {
          message.put("attachment", "/api/conversations/" + thread.id() + "/attachments/" + sequence);
          message.put("attachmentType", contentType);
        }
        message.put("own", own);
        message.put("read", own && sequence <= thread.counterpartRead(subject.userId()));
        result.add(message);
      }
    }
    if (!after) Collections.reverse(result);
    return List.copyOf(result);
  }

  private static long relatedOrder(
      Connection c, AccessSubject subject, ConversationStore.ThreadRow thread) throws SQLException {
    try (var s =
            Sql.prepare(
                c,
                "SELECT id FROM trade_order WHERE listing_id=? AND buyer_id=? AND seller_id=? ORDER"
                    + " BY CASE WHEN status IN"
                    + " ('REQUESTED','WAITING_HANDOVER','WAITING_CONFIRMATION') THEN 0 ELSE 1"
                    + " END,id DESC LIMIT 1",
                thread.listing(),
                thread.buyer(),
                thread.seller());
        var rows = s.executeQuery()) {
      if (!rows.next()) return 0;
      long id = rows.getLong(1);
      var policy = PolicyState.actor(c, subject.userId());
      return AccessControl.allows(
              policy,
              subject,
              Permission.ORDER_READ,
              AccessTarget.order(OrderRepository.get(c, id, false)))
          ? id
          : 0;
    }
  }

  private static long scalar(Connection c, String sql, Object... args) throws SQLException {
    try (var s = Sql.prepare(c, sql, args);
        var rows = s.executeQuery()) {
      rows.next();
      return rows.getLong(1);
    }
  }

  private static void validate(int page, String query) {
    MemberRepository.page(page);
    if (query == null || query.length() > 80) throw new BusinessException(400, "咨询搜索最多输入80个字。");
  }
}
