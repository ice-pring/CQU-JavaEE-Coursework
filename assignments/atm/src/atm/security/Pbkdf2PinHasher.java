package atm.security;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/** PBKDF2 参数是快照 schema 1 的一部分，生产环境需要算法版本迁移。 */
public final class Pbkdf2PinHasher implements PinHasher {
    public static final int ITERATIONS = 60_000;
    private final SecureRandom random = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    @Override public Credential hash(char[] pin) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return new Credential(HEX.formatHex(salt), HEX.formatHex(derive(pin, salt)));
    }

    @Override public boolean verify(char[] pin, Credential credential) {
        return MessageDigest.isEqual(derive(pin, HEX.parseHex(credential.salt())),
                HEX.parseHex(credential.hash()));
    }

    private byte[] derive(char[] pin, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, ITERATIONS, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("当前 JDK 不支持 PBKDF2", e);
        } finally {
            spec.clearPassword();
        }
    }
}
