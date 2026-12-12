package campusloop.application;

import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.AccessTarget;
import campusloop.authorization.Permission;
import campusloop.authorization.PolicyState;
import campusloop.domain.OrderRecord;
import campusloop.domain.OrderStatus;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.Sql;
import campusloop.reliability.NotificationEvents;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

public final class PickupMeetings {
  public record Meeting(int version, Instant startsAt, String place, boolean own, boolean confirmed) {}
  public record View(long listingId, long peerId, String suggestedPlace, Meeting meeting, boolean open,
      boolean canPropose,
      boolean canConfirm) {}

  private static final DateTimeFormatter CAMPUS_TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"));
  private final Database database;
  private final Clock clock;
  private final NotificationEvents notifications;

  public PickupMeetings(Database database, Clock clock, NotificationEvents notifications) {
    this.database = database;
    this.clock = clock;
    this.notifications = notifications;
  }

  public View view(AccessSubject subject, long id) {
    return database.snapshot(c -> {
      var order = OrderRepository.get(c, id, false);
      var policy = requireRead(c, order, subject);
      return view(order, subject.userId(), meeting(c, order.id(), subject.userId()), canSchedule(order, policy, subject));
    });
  }

  // 安排或确认预约都核对当前版本，双方修改交叉时以最后可见版本为准。
  public View change(AccessSubject subject, long id, String action, int version, Instant startsAt, String place) {
    if (!"propose".equals(action) && !"confirm".equals(action))
      throw new BusinessException(400, "请选择提出预约或确认预约。");
    var result = database.transaction(c -> {
      // 与交付和取消共用订单行锁。预约保存时仍须是待交接，改约只推进预约版本。
      var order = OrderRepository.get(c, id, true);
      var policy = requireRead(c, order, subject);
      if (order.isCourier() || order.status() != OrderStatus.WAITING_HANDOVER)
        throw new BusinessException(409, "当前订单阶段无法安排自提预约。");
      if (!canSchedule(order, policy, subject)) throw new BusinessException(403, "当前账号无法操作自提预约。");
      long actor = subject.userId();
      var current = meeting(c, id, actor);
      // 页面提交的是所见方案的版本，防止确认时对方已经改了时间或地点。
      if (version != (current == null ? 0 : current.version()))
        throw new BusinessException(409, "预约刚刚更新，请核对最新时间和地点。");

      boolean confirm = "confirm".equals(action);
      Meeting next;
      if (confirm) {
        if (current == null || current.own() || current.confirmed())
          throw new BusinessException(409, "由收到方案的一方确认尚未确认的预约。");
        requireFuture(current.startsAt());
        Sql.update(c, "UPDATE order_meeting SET confirmed=TRUE,version=? WHERE order_id=?", version + 1, id);
        next = new Meeting(version + 1, current.startsAt(), current.place(), false, true);
      } else {
        String location = place == null ? "" : place.strip();
        if (location.isBlank() || location.length() > 80)
          throw new BusinessException(422, "请填写80字以内的见面地点。");
        requireFuture(startsAt);
        // 改约产生待确认的新方案，旧方案的操作留在时间线上。
        Sql.update(c, """
            MERGE INTO order_meeting(order_id,proposer_id,starts_at,place,confirmed,version) KEY(order_id)
            VALUES(?,?,?,?,FALSE,?)
            """, id, actor, OffsetDateTime.ofInstant(startsAt, ZoneOffset.UTC), location, version + 1);
        next = new Meeting(version + 1, startsAt, location, true, false);
      }

      var now = LocalDateTime.now(clock);
      // 预约、时间线和通知意图一起提交，收件箱在提交成功后更新。
      String title = confirm ? "自提预约已确认" : current == null ? "提出自提预约" : "更新自提预约";
      String description = CAMPUS_TIME.format(next.startsAt()) + " · " + next.place();
      long event = OrderService.event(c, id, actor, "meeting:" + action, title, description, now);
      long peer = actor == order.buyerId() ? order.sellerId() : order.buyerId();
      notifications.append(c, confirm ? "ORDER_MEETING_CONFIRMED" : "ORDER_MEETING_PROPOSED", "ORDER", id,
          event, title, "“" + order.title() + "” · " + description, now, peer);
      return view(order, actor, next, true);
    });
    notifications.deliverSoon();
    return result;
  }

  // 使用服务端时间判定允许预约的范围，避免依赖客户端设备时钟。
  private void requireFuture(Instant startsAt) {
    if (startsAt == null || !startsAt.isAfter(clock.instant()))
      throw new BusinessException(422, "请选择晚于当前时间的自提时间。");
  }

  private static PolicyState requireRead(Connection c, OrderRecord order, AccessSubject subject) throws SQLException {
    OrderRepository.requireParticipant(order, subject.userId());
    var policy = PolicyState.actor(c, subject.userId());
    if (!AccessControl.allows(policy, subject, Permission.ORDER_READ, AccessTarget.order(order)))
      throw new BusinessException(404, "这笔订单暂时找不到了。");
    return policy;
  }

  private static boolean canSchedule(OrderRecord order, PolicyState policy, AccessSubject subject) {
    return !order.isCourier() && order.status() == OrderStatus.WAITING_HANDOVER
        && AccessControl.allows(policy, subject, Permission.CONVERSATION_SEND,
            AccessTarget.user(policy.users().get(subject.userId())));
  }

  private View view(OrderRecord order, long actor, Meeting meeting, boolean canPropose) {
    boolean canConfirm = canPropose && meeting != null && !meeting.own() && !meeting.confirmed()
        && meeting.startsAt().isAfter(clock.instant());
    long peer = actor == order.buyerId() ? order.sellerId() : order.buyerId();
    return new View(order.listingId(), peer, order.pickup(), meeting,
        !order.isCourier() && order.status() == OrderStatus.WAITING_HANDOVER, canPropose, canConfirm);
  }

  private static Meeting meeting(Connection c, long order, long actor) throws SQLException {
    try (var query = Sql.prepare(c, "SELECT * FROM order_meeting WHERE order_id=?", order);
        var rows = query.executeQuery()) {
      if (!rows.next()) return null;
      return new Meeting(rows.getInt("version"), rows.getObject("starts_at", OffsetDateTime.class).toInstant(),
          rows.getString("place"), rows.getLong("proposer_id") == actor, rows.getBoolean("confirmed"));
    }
  }
}
