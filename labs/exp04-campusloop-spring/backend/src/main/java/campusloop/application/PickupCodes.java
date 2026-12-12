package campusloop.application;

import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.AccessTarget;
import campusloop.authorization.Permission;
import campusloop.domain.OrderRecord;
import campusloop.domain.OrderStatus;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.Sql;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class PickupCodes {
  private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
  private static final long PERIOD = Duration.ofSeconds(90).toMillis();
  private static final long ATTEMPT_PERIOD = Duration.ofMinutes(1).toMillis();
  private static final int MAX_ATTEMPTS = 6;
  private final Database database;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();
  private final ConcurrentHashMap<Long, Attempts> attempts = new ConcurrentHashMap<>();

  public PickupCodes(Database database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  public enum Mode { DYNAMIC, STATIC }

  public record Display(Mode mode, String code, Instant expiresAt, Instant serverTime) {}

  private record Key(Mode mode, byte[] seed, long issued, boolean consumed) {}

  private record Attempts(long until, int count) {}

  // 只有订单买家能查看凭据，切换类型或主动换码会更新本单的凭据种子。
  public Display display(AccessSubject subject, long id, Mode preferred, boolean replace) {
    return database.transaction(connection -> {
      var order = OrderRepository.get(connection, id, true);
      if (order.buyerId() != subject.userId()) throw new BusinessException(404, "这笔订单暂时找不到了。");
      AccessControl.require(connection, subject, Permission.ORDER_READ, AccessTarget.order(order));
      requireReady(order);
      var key = load(connection, id);
      long now = clock.millis();
      Mode mode = preferred == null ? (key == null ? Mode.DYNAMIC : key.mode()) : preferred;
      if (key == null || key.mode() != mode || replace) {
        // 切换模式或换码会立即使先前截图失效，刷新页面仍能取回当前有效码。
        byte[] seed = new byte[32];
        random.nextBytes(seed);
        key = new Key(mode, seed, now, false);
        Sql.update(connection, """
            MERGE INTO pickup_handoff(order_id,seed,mode,issued_millis,consumed_at) KEY(order_id)
            VALUES(?,?,?,?,NULL)
            """, id, seed, mode.name(), now);
      }
      long slot = slot(key, now);
      Instant expiration = mode == Mode.DYNAMIC ? Instant.ofEpochMilli(key.issued() + (slot + 1) * PERIOD) : null;
      return new Display(mode, code(id, key, slot), expiration, Instant.ofEpochMilli(now));
    });
  }

  static String normalize(String submitted) {
    return submitted == null ? "" : submitted.strip().toUpperCase(Locale.ROOT);
  }

  void consume(Connection connection, OrderRecord order, String code) throws SQLException {
    requireReady(order);
    if (code.isEmpty()) throw new Rejected("PICKUP_REQUIRED", "请向买家索取交接码，再验证交付。", 422);
    if (!code.matches("[" + ALPHABET + "]{6}"))
      throw new Rejected("PICKUP_INVALID", "请输入6位交接码，注意字母和数字。", 422);
    long id = order.id();
    long now = clock.millis();
    Attempts previous = attempts.get(id);
    if (previous != null && previous.until() > now && previous.count() >= MAX_ATTEMPTS)
      throw new Rejected("PICKUP_THROTTLED", "尝试次数较多，请稍后再验证。", 429);
    var key = load(connection, id);
    if (key == null || key.consumed()) throw new Rejected("PICKUP_REQUIRED", "请让买家打开本单的交接码。", 422);
    long slot = slot(key, now);
    if (!matches(code, code(id, key, slot))) {
      // 订单行锁串行化同一订单的核验，错误次数保存在事务外，失败回滚后限流仍然生效。
      if (attempts.size() > 64) attempts.values().removeIf(attempt -> attempt.until() <= now);
      attempts.put(id, previous == null || previous.until() <= now
          ? new Attempts(now + ATTEMPT_PERIOD, 1) : new Attempts(previous.until(), previous.count() + 1));
      if (slot > 0 && matches(code, code(id, key, slot - 1)))
        throw new Rejected("PICKUP_EXPIRED", "动态码已过期，请扫描或输入买家当前显示的码。", 422);
      throw new Rejected("PICKUP_INVALID", "交接码不匹配，请与买家核对。", 422);
    }

    // 消费凭据与订单进入待确认共用同一数据库事务。
    Sql.update(connection, "UPDATE pickup_handoff SET consumed_at=? WHERE order_id=?",
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC), id);
    attempts.remove(id);
  }

  private static void requireReady(OrderRecord order) {
    if (order.isCourier() || order.status() != OrderStatus.WAITING_HANDOVER)
      throw new BusinessException(409, "当前订单阶段无法使用自提交接码。");
  }

  private static Key load(Connection connection, long id) throws SQLException {
    try (var query = Sql.prepare(connection,
        "SELECT mode,seed,issued_millis,consumed_at FROM pickup_handoff WHERE order_id=?", id);
        var rows = query.executeQuery()) {
      return rows.next() ? new Key(Mode.valueOf(rows.getString(1)), rows.getBytes(2), rows.getLong(3), rows.getObject(4) != null) : null;
    }
  }

  // 根据服务器时间定位动态码周期，静态码固定使用同一个周期编号。
  private static long slot(Key key, long now) {
    return key.mode() == Mode.STATIC ? 0 : Math.max(0, now - key.issued()) / PERIOD;
  }

  private static String code(long id, Key key, long slot) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key.seed(), "HmacSHA256"));
      ByteBuffer payload = ByteBuffer.allocate(20).putLong(id).putLong(slot);
      for (int attempt = 0; ; attempt++) {
        payload.putInt(16, attempt);
        byte[] hash = mac.doFinal(payload.array());
        StringBuilder result = new StringBuilder(6);
        boolean hasDigit = false;
        boolean hasLetter = false;
        for (int i = 0; i < 6; i++) {
          char symbol = ALPHABET.charAt(hash[i] & 31);
          hasDigit |= symbol <= '9';
          hasLetter |= symbol >= 'A';
          result.append(symbol);
        }
        // 按同一订单和时间段重新派生，保证总是同时含数字和字母。
        if (hasDigit && hasLetter) return result.toString();
      }
    } catch (GeneralSecurityException error) {
      throw new IllegalStateException("无法生成交接码", error);
    }
  }

  private static boolean matches(String first, String second) {
    return MessageDigest.isEqual(first.getBytes(StandardCharsets.US_ASCII), second.getBytes(StandardCharsets.US_ASCII));
  }

  public static final class Rejected extends BusinessException {
    private static final long serialVersionUID = 1L;
    private final String code;

    Rejected(String code, String message, int status) {
      super(status, message, "pickupCode");
      this.code = code;
    }

    public String code() { return code; }
  }
}
