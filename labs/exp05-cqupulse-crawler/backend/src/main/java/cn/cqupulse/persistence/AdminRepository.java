package cn.cqupulse.persistence;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 统一账号仓储与 OWASP 口令安全治理组件（对应 {@code admin_account} 表，托管 {@code ADMIN} 与 {@code READER}）。
 * 采用 {@code PBKDF2WithHmacSHA256}（120,000 轮、16B 随机盐、256-bit 派生密钥）自描述摘要存储，
 * 核验阶段采用恒定时间比对防时序攻击，并内置强口令复杂度与弱口令黑名单校验。
 */
public final class AdminRepository {
  /** 账号持久化记录（{@code passwordHash} 为自描述 PBKDF2 摘要，永不直接序列化返回前端）。 */
  public record AdminAccount(long id, String username, String displayName, String passwordHash, String role) {}

  /** PBKDF2 迭代轮次（12 万轮，遵循 OWASP 慢哈希基线以抬高离线字典破解成本）。 */
  private static final int ITERATIONS = 120_000;
  /** 派生密钥位宽（256 bit，与 HMAC-SHA256 输出宽度对齐）。 */
  private static final int KEY_LENGTH = 256;
  private final Database db;
  /** 密码学安全随机数发生器，为每个口令生成独立 16 字节随机盐防彩虹表攻击。 */
  private final SecureRandom random = new SecureRandom();

  public AdminRepository(Database db) {
    this.db = db;
  }

  /**
   * 幂等初始化默认管理员与演示读者账号 {@code 20240001}（已存在则保留原口令与资料）。
   */
  public void ensureDefaultAdmin(String username, String rawPassword, LocalDateTime now) {
    ensureAccount(username, "爬虫平台管理员", rawPassword, "ADMIN", now);
    ensureAccount("20240001", "苏晴（校园读者）", rawPassword, "READER", now);
  }

  /** 事务内幂等确保指定账号存在，不存在时经 PBKDF2 摘要后入库。 */
  public void ensureAccount(String username, String displayName, String rawPassword, String role, LocalDateTime now) {
    db.transaction(conn -> {
      try (var ps = Database.prepare(conn, "SELECT id FROM admin_account WHERE username = ?", username);
           var rs = ps.executeQuery()) {
        if (rs.next()) return null;
      }
      try (var ins = Database.prepare(conn, """
          INSERT INTO admin_account (username, display_name, password_hash, role, created_at)
          VALUES (?, ?, ?, ?, ?)
          """, username, displayName, hashPassword(rawPassword), role, Timestamp.valueOf(now))) {
        ins.executeUpdate();
      }
      return null;
    });
  }

  /** 常见弱口令黑名单（小写比对），阻断高频撞库字典密码。 */
  private static final java.util.Set<String> WEAK_PASSWORDS = java.util.Set.of(
      "12345678", "123456789", "password", "password1", "qwerty123", "abc12345",
      "admin123", "admin1234", "cqu12345", "11111111", "00000000");

  /**
   * 校验强口令基线：8~64 位、无空白、至少包含大小写/数字/特殊符号中 3 类、
   * 禁止弱口令及包含用户名，任一违规抛出 {@link IllegalArgumentException}。
   */
  public static void validatePasswordPolicy(String username, String rawPassword) {
    if (rawPassword == null || rawPassword.length() < 8 || rawPassword.length() > 64) {
      throw new IllegalArgumentException("密码长度须为 8~64 位。");
    }
    if (rawPassword.chars().anyMatch(Character::isWhitespace)) {
      throw new IllegalArgumentException("密码中不能包含空格或空白字符。");
    }
    boolean hasUpper = rawPassword.chars().anyMatch(Character::isUpperCase);
    boolean hasLower = rawPassword.chars().anyMatch(Character::isLowerCase);
    boolean hasDigit = rawPassword.chars().anyMatch(Character::isDigit);
    boolean hasSpecial = rawPassword.chars().anyMatch(ch -> !Character.isLetterOrDigit(ch));
    int categories = (hasUpper ? 1 : 0) + (hasLower ? 1 : 0) + (hasDigit ? 1 : 0) + (hasSpecial ? 1 : 0);
    if (categories < 3) {
      throw new IllegalArgumentException("密码须至少包含大写字母、小写字母、数字、特殊符号中的 3 类。");
    }
    String lowerPwd = rawPassword.toLowerCase(java.util.Locale.ROOT);
    if (WEAK_PASSWORDS.contains(lowerPwd)) {
      throw new IllegalArgumentException("该密码属于常见弱口令，请更换更安全的组合。");
    }
    if (username != null && !username.isBlank()
        && lowerPwd.contains(username.trim().toLowerCase(java.util.Locale.ROOT))) {
      throw new IllegalArgumentException("密码不能包含账号本身。");
    }
  }

  /**
   * 自助注册校园读者账号（角色硬编码为 {@code READER} 杜绝提权）；
   * 格式或口令不合规抛 {@link IllegalArgumentException}，账号已占用抛 {@link IllegalStateException}（由控制层转 409）。
   */
  public AdminAccount registerReader(String username, String displayName, String rawPassword, LocalDateTime now) {
    String cleanUser = username == null ? "" : username.trim();
    String cleanName = (displayName == null || displayName.isBlank()) ? cleanUser : displayName.trim();
    if (!cleanUser.matches("^[A-Za-z0-9_.-]{3,32}$")) {
      throw new IllegalArgumentException("账号需为 3~32 位字母、数字或下划线（可用学号）。");
    }
    validatePasswordPolicy(cleanUser, rawPassword);
    return db.transaction(conn -> {
      try (var check = Database.prepare(conn, "SELECT id FROM admin_account WHERE username = ?", cleanUser);
           var rs = check.executeQuery()) {
        if (rs.next()) {
          throw new IllegalStateException("该账号已被注册，请直接登录或更换账号。");
        }
      }
      String hash = hashPassword(rawPassword);
      try (var ins = conn.prepareStatement("""
          INSERT INTO admin_account (username, display_name, password_hash, role, created_at)
          VALUES (?, ?, ?, 'READER', ?)
          """, java.sql.Statement.RETURN_GENERATED_KEYS)) {
        ins.setString(1, cleanUser);
        ins.setString(2, cleanName);
        ins.setString(3, hash);
        ins.setTimestamp(4, Timestamp.valueOf(now));
        ins.executeUpdate();
        try (var keys = ins.getGeneratedKeys()) {
          keys.next();
          return new AdminAccount(keys.getLong(1), cleanUser, cleanName, hash, "READER");
        }
      }
    });
  }

  /** 按用户名与明文口令核验身份，成功返回对应账号。 */
  public Optional<AdminAccount> authenticate(String username, String rawPassword) {
    if (username == null || rawPassword == null) return Optional.empty();
    return findByUsername(username.trim()).filter(acc -> verifyPassword(rawPassword, acc.passwordHash()));
  }

  /** 按唯一用户名精确查询账号记录。 */
  public Optional<AdminAccount> findByUsername(String username) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn,
          "SELECT id, username, display_name, password_hash, role FROM admin_account WHERE username = ?", username);
           var rs = ps.executeQuery()) {
        if (!rs.next()) return Optional.empty();
        return Optional.of(new AdminAccount(
            rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
      }
    });
  }

  /**
   * 使用独立 16 字节随机盐与 {@code PBKDF2WithHmacSHA256}（120,000 轮）生成自描述摘要
   * {@code pbkdf2$<iterations>$<saltBase64>$<derivedKeyBase64>}。
   */
  public String hashPassword(String password) {
    byte[] salt = new byte[16];
    random.nextBytes(salt);
    byte[] derived = pbkdf2(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH);
    return "pbkdf2$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt)
        + "$" + Base64.getEncoder().encodeToString(derived);
  }

  /**
   * 解析自描述 PBKDF2 摘要并核验口令（迭代轮次与密钥长度取自摘要本身，兼容未来调高参数）。
   */
  public boolean verifyPassword(String rawPassword, String encoded) {
    if (encoded == null || !encoded.startsWith("pbkdf2$")) return false;
    String[] parts = encoded.split("\\$");
    if (parts.length != 4) return false;
    int iter = Integer.parseInt(parts[1]);
    byte[] salt = Base64.getDecoder().decode(parts[2]);
    byte[] expected = Base64.getDecoder().decode(parts[3]);
    byte[] actual = pbkdf2(rawPassword.toCharArray(), salt, iter, expected.length * 8);
    // 恒定时间字节数组比较，防止根据提前返回耗时推断正确摘要前缀（Timing Attack）
    return MessageDigest.isEqual(expected, actual);
  }

  /** 调用 JCA {@code PBKDF2WithHmacSHA256} 派生指定位长密钥字节。 */
  private static byte[] pbkdf2(char[] password, byte[] salt, int iterations, int keyLength) {
    try {
      PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, keyLength);
      SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
      return skf.generateSecret(spec).getEncoded();
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("PBKDF2 算法不可用", ex);
    }
  }
}
