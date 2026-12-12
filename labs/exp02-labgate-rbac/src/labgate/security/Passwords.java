package labgate.security;

import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import labgate.core.AppException;

/** 使用随机盐和PBKDF2生成口令校验值，将迭代次数、盐值与摘要一同编码保存。 */
public final class Passwords {
  private Passwords() {}

  public static String hash(char[] password) {
    if (password.length < 8 || password.length > 128)
      throw new AppException("PASSWORD_LENGTH", "口令长度须为 8–128 位。");
    byte[] salt = new byte[16];
    new SecureRandom().nextBytes(salt);
    return "120000:"
        + Base64.getEncoder().encodeToString(salt)
        + ":"
        + Base64.getEncoder().encodeToString(derive(password, salt, 120000));
  }

  private static byte[] derive(char[] p, byte[] salt, int rounds) {
    PBEKeySpec spec = new PBEKeySpec(p, salt, rounds, 256);
    try {
      return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    } catch (GeneralSecurityException e) {
      throw new AppException("CRYPTO_ERROR", "口令校验组件不可用。", e);
    } finally {
      spec.clearPassword();
    }
  }

  public static boolean verify(char[] p, String encoded) {
    try {
      String[] v = encoded.split(":");
      return v.length == 3
          && MessageDigest.isEqual(
              derive(p, Base64.getDecoder().decode(v[1]), Integer.parseInt(v[0])),
              Base64.getDecoder().decode(v[2]));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }
}
