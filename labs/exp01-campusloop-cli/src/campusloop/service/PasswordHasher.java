package campusloop.service;

import campusloop.domain.Credential;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Base64;

/**
 * 口令派生。使用 JDK 自带的 {@code PBKDF2WithHmacSHA256}，每个账号独立随机盐。
 *
 * <p>参数集中在这里，便于在报告中说明：
 * <ul>
 *   <li>算法：PBKDF2WithHmacSHA256（JDK 标准算法名）</li>
 *   <li>迭代次数：{@value #ITERATIONS}</li>
 *   <li>盐长度：{@value #SALT_BYTES} 字节，使用 {@link SecureRandom} 生成</li>
 *   <li>派生密钥长度：{@value #KEY_LENGTH_BITS} 位</li>
 * </ul>
 *
 * <p>明文口令只在内存中短暂存在，不写入任何实体、日志或展示对象；比对使用
 * {@link MessageDigest#isEqual(byte[], byte[])} 做定时安全比较。
 */
public final class PasswordHasher {

    /** JDK 标准算法名称。 */
    public static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    /** 迭代次数。 */
    public static final int ITERATIONS = 120_000;
    /** 盐长度（字节）。 */
    public static final int SALT_BYTES = 16;
    /** 派生密钥长度（位）。 */
    public static final int KEY_LENGTH_BITS = 256;
    /** 口令长度下限。 */
    public static final int MIN_PASSWORD_LENGTH = 6;
    /** 口令长度上限。 */
    public static final int MAX_PASSWORD_LENGTH = 64;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 校验口令长度，不合法时抛 {@link ValidationException}。 */
    public static void requireAcceptable(String password) {
        if (password == null || password.isEmpty()) {
            throw new ValidationException("密码不能为空");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new ValidationException("密码长度不能少于 " + MIN_PASSWORD_LENGTH + " 位");
        }
        if (password.length() > MAX_PASSWORD_LENGTH) {
            throw new ValidationException("密码长度不能超过 " + MAX_PASSWORD_LENGTH + " 位");
        }
    }

    /** 生成新的盐与派生值。 */
    public Credential hash(String password) {
        requireAcceptable(password);
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] derived = derive(password, salt, ITERATIONS);
        Base64.Encoder encoder = Base64.getEncoder();
        return new Credential(ALGORITHM, ITERATIONS, encoder.encodeToString(salt), encoder.encodeToString(derived));
    }

    /** 校验口令是否与保存的派生资料匹配。任何不匹配都返回 false，不泄露细节。 */
    public boolean matches(String password, Credential credential) {
        if (password == null || credential == null || !ALGORITHM.equals(credential.algorithm())) {
            return false;
        }
        byte[] salt;
        byte[] expected;
        try {
            salt = Base64.getDecoder().decode(credential.saltBase64());
            expected = Base64.getDecoder().decode(credential.hashBase64());
        } catch (IllegalArgumentException error) {
            return false;
        }
        byte[] actual = derive(password, salt, credential.iterations());
        return MessageDigest.isEqual(expected, actual);
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (NoSuchAlgorithmException | InvalidKeySpecException error) {
            throw new IllegalStateException("口令派生失败：" + error.getMessage(), error);
        } finally {
            spec.clearPassword();
        }
    }
}
