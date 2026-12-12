package atm.security;

/** 策略接口，银行服务不依赖具体的 PIN 散列算法。 */
public interface PinHasher {
    record Credential(String salt, String hash) {
        public Credential {
            if (salt == null || !salt.matches("[0-9a-f]{32}")
                    || hash == null || !hash.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("密码凭据格式无效");
        }
    }
    Credential hash(char[] pin);
    boolean verify(char[] pin, Credential credential);
}
