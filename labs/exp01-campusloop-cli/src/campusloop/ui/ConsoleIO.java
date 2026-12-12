package campusloop.ui;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 控制台输入输出。
 *
 * <p>约定：
 * <ul>
 *   <li>统一按行读取；空输入表示「返回上一级」，输入流结束（EOF）表示退出程序；</li>
 *   <li>非法数字、未知编号给出可操作的提示并重新询问，不打印 Java 堆栈；</li>
 *   <li>口令优先使用 {@link Console#readPassword} 隐藏输入，环境不支持时退化为普通读取并明确提示。</li>
 * </ul>
 */
public final class ConsoleIO {

    private final BufferedReader reader;
    private final PrintStream out;
    private final boolean useNativeConsole;
    private final TerminalStyle style;
    private final int lineWidth;
    private boolean inputClosed;
    private boolean animate = true;

    public ConsoleIO() {
        this(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)), System.out, true,
                TerminalStyle.system(), detectedWidth());
    }

    /**
     * 注入自定义输入输出流，便于测试与嵌入（生产路径使用默认构造器）。
     */
    public ConsoleIO(BufferedReader reader, PrintStream out) {
        this(reader, out, false, TerminalStyle.detect(false, Map.of(), false), 78);
    }

    /** 用于精确取证和列宽边界测试；仍调用同一套真实界面代码。 */
    public ConsoleIO(BufferedReader reader, PrintStream out, TerminalStyle style, int columns) {
        this(reader, out, false, style, Math.max(32, Math.min(118, columns)));
    }

    public void setAnimationEnabled(boolean enabled) { animate = enabled; }

    boolean animationsEnabled() {
        return animate && useNativeConsole && System.console() != null && style.colorsEnabled();
    }

    private ConsoleIO(BufferedReader reader, PrintStream out, boolean useNativeConsole,
                      TerminalStyle style, int lineWidth) {
        this.reader = reader;
        this.out = out;
        this.useNativeConsole = useNativeConsole;
        this.style = style;
        this.lineWidth = lineWidth;
    }

    public void setColorMode(String mode) {
        style.setMode(mode);
    }

    int contentWidth() {
        return lineWidth;
    }

    boolean fineArtwork() {
        return useNativeConsole && System.console() != null && "1".equals(System.getenv("CAMPUSLOOP_FINE_ART"));
    }

    Optional<SixelStartup.CellSize> graphicsCells() {
        return useNativeConsole && System.console() != null && style.colorsEnabled()
                ? SixelStartup.cells(System.getenv()) : Optional.empty();
    }

    int terminalRows() {
        if (useNativeConsole) {
            try {
                return Math.max(8, Math.min(200,
                        Integer.parseInt(System.getenv().getOrDefault("CAMPUSLOOP_ROWS", "30"))));
            } catch (NumberFormatException ignored) { }
        }
        return 30;
    }

    String illustration(String text, boolean lid) {
        return style.paint(lid ? TerminalStyle.Tone.LID : TerminalStyle.Tone.ILLUSTRATION, text);
    }

    public String accent(String text) {
        return style.paint(TerminalStyle.Tone.ACCENT, text);
    }

    public String strong(String text) {
        return style.paint(TerminalStyle.Tone.STRONG, text);
    }

    public String muted(String text) {
        return style.paint(TerminalStyle.Tone.MUTED, text);
    }

    public String positive(String text) {
        return style.paint(TerminalStyle.Tone.SUCCESS, text);
    }

    public String warning(String text) {
        return style.paint(TerminalStyle.Tone.WARNING, text);
    }

    public String negative(String text) {
        return style.paint(TerminalStyle.Tone.ERROR, text);
    }

    /** 读取一行原始输入（已去两端空白）。返回 null 表示输入流结束。 */
    public String readRaw(String prompt) {
        out.print(accent(prompt));
        out.flush();
        try {
            String line = reader.readLine();
            if (line == null) {
                inputClosed = true;
                return null;
            }
            return line.trim();
        } catch (IOException error) {
            inputClosed = true;
            return null;
        }
    }

    /** 读取非空的一行；空输入或输入流结束返回 {@link Optional#empty()}。 */
    public Optional<String> readLine(String prompt) {
        String raw = readRaw(prompt);
        if (raw == null || raw.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(raw);
    }

    /** 读取口令，尽量不回显。 */
    public Optional<String> readPassword(String prompt) {
        Console console = useNativeConsole ? System.console() : null;
        if (console == null) {
            return readLine(prompt + "（当前环境无法隐藏输入）：");
        }
        char[] chars = console.readPassword("%s", accent(prompt));
        if (chars == null) {
            inputClosed = true;
            return Optional.empty();
        }
        String value = new String(chars);
        Arrays.fill(chars, '\0');
        return value.isEmpty() ? Optional.empty() : Optional.of(value);
    }

    /** 读取 0..max 的编号；空输入或 EOF 返回 {@link Optional#empty()}，非法输入重试。 */
    public Optional<Integer> readChoice(String prompt, int max) {
        while (true) {
            Optional<String> raw = readLine(prompt);
            if (raw.isEmpty()) {
                return Optional.empty();
            }
            int value;
            try {
                value = Integer.parseInt(raw.get());
            } catch (NumberFormatException error) {
                println("「" + raw.get() + "」不是有效编号，请输入数字。");
                continue;
            }
            if (value < 0 || value > max) {
                println("请输入 0 到 " + max + " 之间的编号。");
                continue;
            }
            return Optional.of(value);
        }
    }

    /** 读取 1..5 的评分；空输入或 EOF 返回 {@link Optional#empty()}。 */
    public Optional<Integer> readRating(String prompt) {
        while (true) {
            Optional<String> raw = readLine(prompt);
            if (raw.isEmpty()) {
                return Optional.empty();
            }
            try {
                int value = Integer.parseInt(raw.get());
                if (value < 1 || value > 5) {
                    println("评分必须是 1 到 5 之间的整数。");
                    continue;
                }
                return Optional.of(value);
            } catch (NumberFormatException error) {
                println("「" + raw.get() + "」不是有效评分，请输入 1 到 5 的整数。");
            }
        }
    }

    /** 读取 y/n；空输入或 EOF 返回 {@link Optional#empty()}。 */
    public Optional<Boolean> readYesNo(String prompt) {
        while (true) {
            Optional<String> raw = readLine(prompt);
            if (raw.isEmpty()) {
                return Optional.empty();
            }
            String value = raw.get().toLowerCase();
            if (value.equals("y") || value.equals("yes") || value.equals("是")) {
                return Optional.of(Boolean.TRUE);
            }
            if (value.equals("n") || value.equals("no") || value.equals("否")) {
                return Optional.of(Boolean.FALSE);
            }
            println("请输入 y 或 n。");
        }
    }

    public boolean isInputClosed() {
        return inputClosed;
    }

    public void print(String text) {
        out.print(text);
        out.flush();
    }

    public void println(String text) {
        out.println(text);
    }

    public void blank() {
        out.println();
    }

    /** 只用于用户主动开启的分屏导览；未知终端与捕获流保留完整滚动文本。 */
    public void newScreen() {
        if (useNativeConsole && System.console() != null && style.colorsEnabled()) {
            out.print("\u001b[2J\u001b[H");
            out.flush();
        } else {
            blank();
        }
    }

    public void rule() {
        out.println(muted("  " + "─".repeat(Math.min(lineWidth - 2, 58))));
    }

    public void heading(String text) {
        blank();
        out.println(accent("  " + text));
        rule();
    }

    public void hint(String text) {
        out.println("   " + text);
    }

    public void success(String text) {
        out.println(positive("[完成]") + " " + TerminalText.clean(text));
    }

    public void failure(String text) {
        out.println(negative("[失败]") + " " + TerminalText.clean(text));
    }

    public void info(String text) {
        out.println(accent("[提示]") + " " + TerminalText.clean(text));
    }

    public void menuItem(int number, String title) {
        int detailsAt = title.indexOf('（');
        String primary = detailsAt < 0 ? title : title.substring(0, detailsAt);
        String details = detailsAt < 0 ? "" : title.substring(detailsAt);
        out.println("  " + (number == 0 ? muted("0.") : accent(number + ".")) + " "
                + TerminalText.clean(primary) + muted(details));
    }

    /** 字段按终端列宽折行，后续行与字段内容对齐；正文不会因中文长度而被截断。 */
    public void field(String label, String value) {
        field(label, value, false);
    }

    public void field(String label, String value, boolean needsAttention) {
        String prefix = "   " + TerminalText.clean(label) + "：";
        String continuation = " ".repeat(TerminalText.width(prefix));
        List<String> lines = TerminalText.wrap(value, Math.max(12, lineWidth - TerminalText.width(prefix)));
        for (int index = 0; index < lines.size(); index++) {
            out.println((index == 0 ? muted(prefix) : continuation)
                    + (needsAttention ? warning(lines.get(index)) : TerminalText.clean(lines.get(index))));
        }
    }

    public void paragraph(String text) {
        for (String line : TerminalText.wrap(text, lineWidth - 3)) {
            out.println("   " + line);
        }
    }

    /** 只为已经发生的交易阶段着色；取消分支单独呈现。 */
    public void orderProgress(int reached) {
        if (reached < 0) {
            field("交易进度", "已取消 · 流程终止，保留交易记录");
            return;
        }
        String[] stages = {"下单", "接单", "交付", "确认"};
        StringBuilder line = new StringBuilder(muted("   交易进度："));
        for (int index = 0; index < stages.length; index++) {
            if (index > 0) {
                line.append(muted(" -> "));
            }
            String stage = index == reached ? "[" + stages[index] + "]" : stages[index];
            line.append(index < reached || reached == 3 ? positive(stage)
                    : index == reached ? accent(stage) : muted(stage));
        }
        out.println(line);
    }

    private static int detectedWidth() {
        try {
            int columns = Integer.parseInt(System.getenv().getOrDefault("CAMPUSLOOP_COLUMNS", "80"));
            return Math.max(32, Math.min(118, columns - 2));
        } catch (NumberFormatException error) {
            return 78;
        }
    }
}
