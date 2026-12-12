package labgate.core;

/** 集中校验输入字段，提供一致的业务错误提示。 */
public final class Checks {
  private Checks() {}

  public static String text(String value, String name, int max) {
    if (value == null
        || value.isBlank()
        || value.length() > max
        || value
            .codePoints()
            .anyMatch(
                c ->
                    Character.isISOControl(c)
                        || Character.getType(c) == Character.FORMAT
                        || c == 0x2028
                        || c == 0x2029))
      throw new AppException("INVALID_INPUT", name + "须为 1–" + max + " 个可见字符。");
    return value.strip();
  }

  public static String code(String value) {
    if (value == null || !value.matches("[a-z][a-z0-9_.:-]{2,59}"))
      throw new AppException("INVALID_CODE", "权限编码需为 3–60 位小写字母、数字或 _ . : -，以字母开头。");
    return value;
  }

  public static void require(boolean condition, String code, String message) {
    if (!condition) throw new AppException(code, message);
  }
}
