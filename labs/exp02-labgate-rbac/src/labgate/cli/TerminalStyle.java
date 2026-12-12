package labgate.cli;

/** 结合启动器的能力检测与当前输出环境，选择ANSI或纯文本展示。 */
public final class TerminalStyle {
  private final boolean color;

  public TerminalStyle(boolean disabled) {
    color =
        !disabled
            && System.getenv("NO_COLOR") == null
            && !"dumb".equals(System.getenv("TERM"))
            && "1".equals(System.getenv("LABGATE_ANSI"))
            && System.console() != null;
  }

  public String cyan(String s) {
    return paint("36", s);
  }

  public boolean enabled() {
    return color;
  }

  public String clearPage() {
    return color ? "\u001b[2J\u001b[H" : "";
  }

  public String dim(String s) {
    return paint("90", s);
  }

  public String good(String s) {
    return paint("32", s);
  }

  public String bad(String s) {
    return paint("31", s);
  }

  public String gold(String s) {
    return paint("33", s);
  }

  private String paint(String code, String s) {
    return color ? "\u001b[" + code + "m" + s + "\u001b[0m" : s;
  }
}
