package campusloop.domain;

/**
 * 口令派生资料的只读载体。
 *
 * <p>只保存算法名称、迭代次数、盐与散列值，**不保存明文口令**。使用 {@link #toString()} 时一律隐藏内容，
 * 避免口令资料被打印到控制台或日志。密码学参数由服务层的派生实现决定。
 */
public record Credential(String algorithm, int iterations, String saltBase64, String hashBase64) {

    public Credential {
        algorithm = Texts.requireNonBlank(algorithm, "派生算法", 40);
        if (iterations <= 0) {
            throw new IllegalArgumentException("迭代次数必须为正数");
        }
        saltBase64 = Texts.requireNonBlank(saltBase64, "盐值", 200);
        hashBase64 = Texts.requireNonBlank(hashBase64, "口令散列", 200);
    }

    @Override
    public String toString() {
        return "Credential[已隐藏]";
    }
}
