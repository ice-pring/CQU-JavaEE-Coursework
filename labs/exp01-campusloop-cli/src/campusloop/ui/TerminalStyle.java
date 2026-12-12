package campusloop.ui;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** 只负责终端样式；不改变业务文本、状态或权限。使用终端自己的基础调色板。 */
public final class TerminalStyle {

    public enum Tone {
        ACCENT("36"), STRONG("1"), MUTED("90"), SUCCESS("32"), WARNING("33"), ERROR("31"),
        ILLUSTRATION("38;2;255;193;90"), LID("38;2;255;208;128");

        private final String code;

        Tone(String code) {
            this.code = code;
        }
    }

    private enum Mode { AUTO, ALWAYS, NEVER }

    private final boolean automaticColor;
    private final boolean colorSupported;
    private Mode mode = Mode.AUTO;

    private TerminalStyle(boolean automaticColor, boolean colorSupported) {
        this.automaticColor = automaticColor;
        this.colorSupported = colorSupported;
    }

    /**
     * 自动模式只在交互终端且有明确支持依据时使用颜色。
     * Windows必须由启动脚本实际探测并启用VT输出，不凭终端名称猜测。
     */
    public static TerminalStyle detect(boolean interactive, Map<String, String> environment, boolean windows) {
        Objects.requireNonNull(environment, "环境信息不能为空");
        boolean supported = !windows || (interactive && "1".equals(environment.get("CAMPUSLOOP_ANSI")));
        boolean allowed = interactive
                && environment.getOrDefault("NO_COLOR", "").isEmpty()
                && !"dumb".equalsIgnoreCase(environment.getOrDefault("TERM", ""));
        return new TerminalStyle(allowed && supported, supported);
    }

    public static TerminalStyle system() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        return detect(System.console() != null, System.getenv(), windows);
    }

    /** always可覆盖NO_COLOR等自动偏好；Windows仍必须有实际的能力确认。 */
    public void setMode(String value) {
        mode = switch (value.toLowerCase(Locale.ROOT)) {
            case "auto" -> Mode.AUTO;
            case "always" -> Mode.ALWAYS;
            case "never" -> Mode.NEVER;
            default -> throw new IllegalArgumentException("--color 只接受 auto、always 或 never，实际是：" + value);
        };
    }

    public boolean colorsEnabled() {
        return colorSupported && (mode == Mode.ALWAYS || (mode == Mode.AUTO && automaticColor));
    }

    public String paint(Tone tone, String text) {
        String safeText = TerminalText.clean(text);
        if (!colorsEnabled() || safeText.isEmpty()) {
            return safeText;
        }
        // 每段立即重置，提示符之后的键盘输入和后续PowerShell输出不会继承颜色。
        return "\u001b[" + tone.code + "m" + safeText + "\u001b[0m";
    }
}
