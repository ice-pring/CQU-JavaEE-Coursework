package campusloop.application;

import campusloop.authorization.*;
import campusloop.persistence.*;
import java.sql.*;
import java.time.*;
import java.util.Map;
import java.util.TreeMap;

// 消息、连续序号、幂等结果与权威审计共用事务；身份来自每次请求。
public final class ConversationService {
  public record Receipt(long thread, long sequence) {}
  public record Attachment(String type, byte[] bytes) {}
  private record Content(String body, Attachment attachment) {
    String digest(String context) {
      return Passwords.digest(attachment == null ? context + body
          : "attachment:" + context + attachment.type() + ":" + Passwords.digest(attachment.bytes()));
    }
  }

  private final Database database;
  private final Clock clock;

  public ConversationService(Database database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  // 首次留言固定咨询上下文；同一商品与买家的会话沿用已有记录，重试返回原消息回执。
  public Receipt open(
      AccessSubject subject, long sourceId, boolean fromOrder, String supplied, String key) {
    return open(subject, sourceId, fromOrder, new Content(body(supplied), null), key);
  }

  public Receipt openAttachment(AccessSubject subject, long sourceId, boolean fromOrder, Attachment file, String key) {
    return open(subject, sourceId, fromOrder, attachmentContent(file), key);
  }

  // 首条消息先确定商品、买家和卖家上下文，再复用或建立该商品下的会话。
  private Receipt open(AccessSubject subject, long sourceId, boolean fromOrder, Content content, String key) {
    key(key);
    String hash = content.digest((fromOrder ? "order:" : "listing:") + sourceId + "\n");
    return database.transaction(
        c -> {
          actorLock(c, subject.userId());
          var authorization = ConversationStore.authorize(c, subject, true);
          Receipt replay = replay(c, subject.userId(), key, hash);
          if (replay != null) {
            ConversationStore.participant(
                ConversationStore.get(c, replay.thread(), false), subject.userId());
            return replay;
          }
          // 同一买家对同一商品复用原会话，订单入口与商品入口都走这条规则。
          var source = ConversationStore.source(c, subject, sourceId, fromOrder, true);
          requireRecipient(c, source.counterpart(subject.userId()));
          long id = source.existing();
          if (id == 0)
            id =
                Sql.insert(
                    c,
                    "INSERT INTO"
                        + " inquiry_thread(listing_id,buyer_id,seller_id,context_title,context_image,context_price,context_version,context_campus,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?)",
                    source.listing(),
                    source.buyer(),
                    source.seller(),
                    source.title(),
                    source.image(),
                    source.price(),
                    source.contentVersion(),
                    source.campus(),
                    LocalDateTime.now(clock),
                    LocalDateTime.now(clock));
          var thread = ConversationStore.get(c, id, true);
          ConversationStore.participant(thread, subject.userId());
          return append(c, subject, thread, content, key, hash, authorization, "chat:start");
        });
  }

  // 先锁发送者以串行核对提交键，再锁会话分配序号，保持消息、幂等记录和审计一致。
  public Receipt send(AccessSubject subject, long id, String supplied, String key) {
    return send(subject, id, new Content(body(supplied), null), key);
  }

  public Receipt sendAttachment(AccessSubject subject, long id, Attachment file, String key) {
    return send(subject, id, attachmentContent(file), key);
  }

  public void retract(AccessSubject subject, long id, long sequence) {
    database.transaction(c -> {
      var authorization = ConversationStore.authorize(c, subject, true);
      var thread = ConversationStore.get(c, id, true);
      ConversationStore.participant(thread, subject.userId());
      try (var query = Sql.prepare(c, """
          SELECT m.sender_id,m.created_at,r.retracted_at,
            CASE WHEN a.sequence_no IS NULL THEN m.body ELSE NULL END AS editable_body
          FROM inquiry_message m LEFT JOIN inquiry_retraction r
            ON r.thread_id=m.thread_id AND r.sequence_no=m.sequence_no
          LEFT JOIN inquiry_attachment a ON a.thread_id=m.thread_id AND a.sequence_no=m.sequence_no
          WHERE m.thread_id=? AND m.sequence_no=?
          """, id, sequence); var rows = query.executeQuery()) {
        if (!rows.next() || rows.getLong(1) != subject.userId()
            || sequence <= thread.deletedSequence(subject.userId()))
          throw new BusinessException(404, "找不到可撤回的消息。");
        if (rows.getObject(3) != null) return null;
        var now = LocalDateTime.now(clock);
        if (!now.isBefore(rows.getObject(2, LocalDateTime.class).plusMinutes(2)))
          throw new BusinessException(409, "消息已超过两分钟，无法撤回。");
        // 已撤回的文字只保存在作者的重编入口；附件随撤回移除，普通消息正文清空。
        Sql.update(c, """
            INSERT INTO inquiry_retraction(thread_id,sequence_no,retracted_at,editable_body) VALUES(?,?,?,?)
            """, id, sequence, now, rows.getString("editable_body"));
        Sql.update(c, "DELETE FROM inquiry_attachment WHERE thread_id=? AND sequence_no=?", id, sequence);
        Sql.update(c, "UPDATE inquiry_message SET body='' WHERE thread_id=? AND sequence_no=?", id, sequence);
        audit(c, subject, thread, "chat:retract", sequence, 0, authorization);
        return null;
      }
    });
  }

  private static Content attachmentContent(Attachment file) {
    return new Content(file.type().startsWith("video/") ? "[视频]" : "[图片]", file);
  }

  private Receipt send(AccessSubject subject, long id, Content content, String key) {
    key(key);
    String hash = content.digest("send:" + id + "\n");
    return database.transaction(
        c -> {
          actorLock(c, subject.userId());
          var authorization = ConversationStore.authorize(c, subject, true);
          var thread = ConversationStore.get(c, id, true);
          ConversationStore.participant(thread, subject.userId());
          Receipt replay = replay(c, subject.userId(), key, hash);
          if (replay != null) return replay;
          requireRecipient(c, thread.counterpart(subject.userId()));
          return append(c, subject, thread, content, key, hash, authorization, "chat:send");
        });
  }

  // 已读游标只能向前推进，且最多到实际存在的末条消息，避免提前读掉后来到达的消息。
  // 已读游标只向前推进，客户端不会把随后到达的新消息一起标成已读。
  public long read(AccessSubject subject, long id, long through) {
    if (through < 0) throw new BusinessException(400, "已读消息位置无效。");
    return database.transaction(
        c -> {
          var authorization = ConversationStore.authorize(c, subject, false);
          var thread = ConversationStore.get(c, id, true);
          ConversationStore.participant(thread, subject.userId());
          long next = Math.min(through, thread.lastSequence());
          if (next <= thread.unreadAfter(subject.userId()))
            return thread.readSequence(subject.userId());
          String column =
              subject.userId() == thread.buyer() ? "buyer_read_sequence" : "seller_read_sequence";
          Sql.update(c, "UPDATE inquiry_thread SET " + column + "=? WHERE id=?", next, id);
          audit(c, subject, thread, "chat:read", next, 0, authorization);
          return next;
        });
  }

  // 按选中时的消息序号删除本人视图；批次统一顺序加锁，保留稍后到达的消息与对方记录。
  public void delete(AccessSubject subject, Map<Long, Long> selection) {
    if (selection.isEmpty() || selection.size() > ConversationRepository.PAGE_SIZE)
      throw new BusinessException(400, "请选择本页要删除的会话。");
    long actor = subject.userId();
    var targets = new TreeMap<>(selection);
    database.transaction(
        c -> {
          // 整批删除在同一事务里完成，任一会话校验失败时回滚已更新的游标。
          var authorization = ConversationStore.authorize(c, subject, false);
          for (var target : targets.entrySet()) {
            long id = target.getKey(), through = target.getValue();
            if (id < 1 || through < 1) throw new BusinessException(400, "会话选择无效，请重新勾选。");
            var thread = ConversationStore.get(c, id, true);
            ConversationStore.participant(thread, actor);
            if (through > thread.lastSequence())
              throw new BusinessException(409, "消息位置已变化，请重新勾选。");
            // 只移动操作者的游标，晚于勾选位置到达的消息仍能显示。
            if (through <= thread.deletedSequence(actor)) continue;
            String column = actor == thread.buyer() ? "buyer_deleted_sequence" : "seller_deleted_sequence";
            Sql.update(c, "UPDATE inquiry_thread SET " + column + "=? WHERE id=?", through, id);
            Sql.update(c, """
                UPDATE inquiry_retraction SET editable_body=NULL
                WHERE thread_id=? AND sequence_no<=? AND editable_body IS NOT NULL AND EXISTS (
                  SELECT 1 FROM inquiry_message m WHERE m.thread_id=inquiry_retraction.thread_id
                    AND m.sequence_no=inquiry_retraction.sequence_no AND m.sender_id=?
                )
                """, id, through, actor);
            audit(c, subject, thread, "chat:delete", through, 0, authorization);
          }
          return null;
        });
  }

  private Receipt append(
      Connection c,
      AccessSubject subject,
      ConversationStore.ThreadRow thread,
      Content content,
      String key,
      String hash,
      ConversationStore.Authorization authorization,
      String action)
      throws SQLException {
    // 调用方持有会话行锁，消息序号、会话末尾和重试回执一次提交。
    long sequence = thread.lastSequence() + 1;
    LocalDateTime now = LocalDateTime.now(clock);
    Sql.update(
        c,
        "INSERT INTO inquiry_message VALUES(?,?,?,?,?)",
        thread.id(),
        sequence,
        subject.userId(),
        content.body(),
        now);
    if (content.attachment() != null)
      Sql.update(c, "INSERT INTO inquiry_attachment VALUES(?,?,?,?)", thread.id(), sequence,
          content.attachment().type(), content.attachment().bytes());
    Sql.update(
        c,
        "UPDATE inquiry_thread SET last_sequence=?,updated_at=? WHERE id=?",
        sequence,
        now,
        thread.id());
    Sql.update(
        c,
        "INSERT INTO inquiry_request VALUES(?,?,?,?,?)",
        subject.userId(),
        key,
        hash,
        thread.id(),
        sequence);
    audit(c, subject, thread, action, sequence, content.attachment() == null ? content.body().length() : 0, authorization);
    return new Receipt(thread.id(), sequence);
  }

  private void audit(
      Connection c,
      AccessSubject subject,
      ConversationStore.ThreadRow thread,
      String action,
      long sequence,
      int characters,
      ConversationStore.Authorization authorization)
      throws SQLException {
    var target =
        new AccessTarget(
            "USER",
            subject.userId(),
            subject.userId(),
            thread.counterpart(subject.userId()),
            thread.campus(),
            thread.listing(),
            false);
    AuditStore.write(
        c,
        subject,
        action,
        target,
        "SUCCESS",
        authorization.policy().revision(),
        "商品咨询 #" + thread.id() + "：" + switch (action) {
          case "chat:read" -> "读至" + sequence;
          case "chat:delete" -> "清理本人的记录至" + sequence;
          case "chat:retract" -> "撤回消息" + sequence;
          default -> "发送消息" + sequence;
        },
        "会话="
            + thread.id()
            + "；消息序号="
            + sequence
            + "；字符="
            + characters
            + "\n"
            + String.join("\n", authorization.decision().trace()),
        clock);
  }

  private static void actorLock(Connection c, long actor) throws SQLException {
    try (var s = Sql.prepare(c, "SELECT id FROM app_user WHERE id=? FOR UPDATE", actor);
        var r = s.executeQuery()) {
      if (!r.next()) throw new BusinessException(401, "登录后就能发送商品咨询。");
    }
  }

  private static void requireRecipient(Connection c, long id) throws SQLException {
    if (!CatalogRepository.user(c, id).enabled())
      throw new BusinessException(409, "对方账号已停用，历史记录继续保留。");
  }

  // 提交键匹配正文或附件摘要后，重试可拿到已经写入的消息序号。
  private static Receipt replay(Connection c, long actor, String key, String hash)
      throws SQLException {
    try (var s =
            Sql.prepare(
                c,
                "SELECT request_hash,thread_id,sequence_no FROM inquiry_request WHERE actor_id=?"
                    + " AND request_key=?",
                actor,
                key);
        var r = s.executeQuery()) {
      if (!r.next()) return null;
      if (!hash.equals(r.getString(1))) throw new BusinessException(409, "同一提交凭据的消息内容已变化，请刷新后再发送。");
      return new Receipt(r.getLong(2), r.getLong(3));
    }
  }

  private static void key(String key) {
    if (key == null || !key.matches("[a-zA-Z0-9-]{20,80}"))
      throw new BusinessException(400, "发送凭据已更新，请刷新后重新提交。");
  }

  private static String body(String text) {
    String body = text == null ? "" : text.strip();
    if (body.isEmpty() || body.length() > 1000) throw new BusinessException(422, "消息请填写1—1000个字符。");
    return body;
  }
}
