package campusloop.ui;

import campusloop.demo.DemoData;

import java.util.Arrays;
import java.util.function.Consumer;

/** 三面等分、底部落在一个角点的纸箱；两片盖板沿相对的平行箱边打开。 */
final class StartupScreen {
    // 只为标题使用像素字标；半高块使像素接近正方形，不改变纸箱和业务文字。
    private static final String[] LARGE_WORDMARK = pixelWord(
            "01110/10001/10000/10000/10000/10001/01110",
            "01110/10001/10001/11111/10001/10001/10001",
            "10001/11011/10101/10101/10001/10001/10001",
            "11110/10001/10001/11110/10000/10000/10000",
            "10001/10001/10001/10001/10001/10001/01110",
            "01111/10000/10000/01110/00001/00001/11110",
            "10000/10000/10000/10000/10000/10000/11111",
            "01110/10001/10001/10001/10001/10001/01110",
            "01110/10001/10001/10001/10001/10001/01110",
            "11110/10001/10001/11110/10000/10000/10000");
    private static final String[] COMPACT_WORDMARK = pixelWord(
            "011/100/100/100/011", "010/101/111/101/101",
            "101/111/101/101/101", "110/101/110/100/100",
            "101/101/101/101/111", "011/100/010/001/110",
            "100/100/100/100/111", "010/101/101/101/010",
            "010/101/101/101/010", "110/101/110/100/100");

    private StartupScreen() { }

    static void show(ConsoleIO io, boolean demoMode) {
        int rows = Math.min(16, Math.max(6, io.terminalRows() - 6));
        int columns = Math.min(26, io.contentWidth() - 6);
        columns = Math.max(12, Math.min(columns, (int) Math.round(rows * 1.62)));
        rows = Math.max(6, Math.min(rows, (int) Math.round(columns / 1.62)));
        boolean wide = io.contentWidth() >= columns + 33 && rows >= 8;
        boolean fine = io.fineArtwork();
        io.blank();
        if (!SixelStartup.show(io)) {
            if (io.animationsEnabled() && io.terminalRows() >= 16 && !Thread.currentThread().isInterrupted()) {
                animate(io, rows, columns, wide, fine);
            } else {
                draw(io, StartupArtwork.frame(StartupArtwork.OPEN_ANGLE, columns, rows, fine), wide);
            }
            if (!wide) {
                io.blank();
                stackedBrand(io);
            }
        }
        io.blank();
        note(io, (demoMode ? "演示空间" : "校园交易空间") + " · 数据仅保留至本次退出");
        if (demoMode) { note(io, "演示账号可快捷登录 · 口令 " + DemoData.PASSWORD + "（仅用于课堂演示）"); }
    }

    private static void animate(ConsoleIO io, int rows, int columns, boolean wide, boolean fine) {
        boolean drawn = false;
        StartupArtwork.Frame opened = StartupArtwork.frame(StartupArtwork.OPEN_ANGLE, columns, rows, fine);
        try {
            for (int step = 0; step < 17; step++) {
                if (drawn) { rewind(io, rows); }
                double progress = step / 17.0;
                double angle = StartupArtwork.OPEN_ANGLE * (1 - Math.pow(1 - progress, 3));
                draw(io, StartupArtwork.frame(angle, columns, rows, fine), wide, new String[0]);
                drawn = true;
                // 末段盖板位移很小，缩短停留，让字标紧接展开。
                if (!pause(step == 0 ? 200 : step >= 13 ? 12 : 35)) { break; }
            }
            if (drawn) { rewind(io, rows); }
            draw(io, opened, wide, new String[0]);
            drawn = true;
            if (wide && !Thread.currentThread().isInterrupted()) {
                animateBrand(io, io.contentWidth() - 7 - columns, rows, labels -> {
                    rewind(io, rows);
                    draw(io, opened, true, labels);
                });
            }
        } finally {
            if (drawn) { rewind(io, rows); }
            draw(io, opened, wide);
        }
    }

    private static void draw(ConsoleIO io, StartupArtwork.Frame mark, boolean wide) {
        String[] labels = brandBlock(io, io.contentWidth() - 7 - TerminalText.width(mark.text(0)), mark.rows());
        draw(io, mark, wide, labels);
    }

    private static void draw(ConsoleIO io, StartupArtwork.Frame mark, boolean wide, String[] labels) {
        int header = Math.max(0, (mark.rows() - labels.length) / 2);
        StringBuilder frame = new StringBuilder();
        for (int row = 0; row < mark.rows(); row++) {
            frame.append("   ").append(mark.styled(io, row));
            if (wide) {
                int index = row - header;
                String label = index >= 0 && index < labels.length ? labels[index] : "";
                frame.append("    ").append(label);
            }
            frame.append(System.lineSeparator());
        }
        io.print(frame.toString());
    }

    /** 固定的右侧品牌区；窄窗口缩小字标，字形未验证时保留普通名称。 */
    static String[] brandBlock(ConsoleIO io, int columns, int rows) {
        String[] title = title(io, columns, rows);
        return brandBlock(io, title, title[0].length(), -1);
    }

    private static String[] title(ConsoleIO io, int columns, int rows) {
        String[] title = {"CampusLoop"};
        if (io.fineArtwork()) {
            if (columns >= LARGE_WORDMARK[0].length() && rows >= LARGE_WORDMARK.length + 7) {
                title = LARGE_WORDMARK;
            } else if (columns >= COMPACT_WORDMARK[0].length() && rows >= COMPACT_WORDMARK.length + 7) {
                title = COMPACT_WORDMARK;
            }
        }
        return title;
    }

    private static String[] brandBlock(ConsoleIO io, String[] title, int visibleColumns, int bouncingLetter) {
        boolean pixel = title.length > 1;
        String[] visible = pixel ? revealTitle(title, visibleColumns, bouncingLetter) : title;
        String[] block = new String[title.length + 7];
        Arrays.fill(block, "");
        for (int line = 0; line < title.length; line++) { block[line] = io.strong(visible[line]); }
        for (int line = 1; line <= 3; line++) {
            int indent = pixel ? Math.max(0, (title[0].length() - TerminalText.width(brandText(line))) / 2) : 0;
            block[title.length + (line - 1) * 3] = " ".repeat(indent) + brandLine(io, line);
        }
        return block;
    }

    /** 每个字母从左向右显现，只在字形内部下弹一个像素，不移动整块布局。 */
    static void animateBrand(ConsoleIO io, int columns, int rows, Consumer<String[]> renderer) {
        String[] title = title(io, columns, rows);
        String[] finished = brandBlock(io, title, title[0].length(), -1);
        if (title.length == 1 || !io.animationsEnabled() || Thread.currentThread().isInterrupted()) {
            renderer.accept(finished);
            return;
        }
        int glyphWidth = title == LARGE_WORDMARK ? 5 : 3;
        int pitch = glyphWidth + 1;
        int letters = (title[0].length() + 1) / pitch;
        try {
            for (int letter = 0; letter < letters; letter++) {
                int start = letter * pitch;
                renderer.accept(brandBlock(io, title, start + (glyphWidth + 1) / 2, letter));
                if (!pause(14)) { return; }
                renderer.accept(brandBlock(io, title, start + glyphWidth, letter));
                if (!pause(14)) { return; }
                renderer.accept(brandBlock(io, title, start + glyphWidth, -1));
                if (!pause(30)) { return; }
            }
        } finally {
            // 中断或重绘失败也尝试收束到完整名称，避免留下半个标题。
            renderer.accept(finished);
        }
    }

    static void stackedBrand(ConsoleIO io) {
        int columns = io.contentWidth() - 3;
        if (io.animationsEnabled() && title(io, columns, Integer.MAX_VALUE).length > 1) {
            int rows = title(io, columns, Integer.MAX_VALUE).length + 3;
            io.print(System.lineSeparator().repeat(rows));
            animateBrand(io, columns, Integer.MAX_VALUE, labels -> {
                rewind(io, rows);
                printStackedBrand(io, labels);
            });
        } else {
            printStackedBrand(io, brandBlock(io, columns, Integer.MAX_VALUE));
        }
    }

    private static void printStackedBrand(ConsoleIO io, String[] labels) {
        for (String line : labels) {
            if (!line.isEmpty()) { io.println("   " + line); }
        }
    }

    private static String[] revealTitle(String[] title, int visibleColumns, int bouncingLetter) {
        int glyphWidth = title == LARGE_WORDMARK ? 5 : 3;
        int bounceStart = bouncingLetter < 0 ? -1 : bouncingLetter * (glyphWidth + 1);
        String[] frame = new String[title.length];
        for (int row = 0; row < title.length; row++) {
            StringBuilder line = new StringBuilder();
            for (int column = 0; column < title[row].length(); column++) {
                char cell = title[row].charAt(column);
                if (column >= visibleColumns) {
                    cell = ' ';
                } else if (bounceStart >= 0 && column >= bounceStart && column < bounceStart + glyphWidth) {
                    char above = row == 0 ? ' ' : title[row - 1].charAt(column);
                    cell = pixel(above == '▄' || above == '█', cell == '▀' || cell == '█');
                }
                line.append(cell);
            }
            frame[row] = line.toString();
        }
        return frame;
    }

    private static String[] pixelWord(String... glyphs) {
        String[][] letters = Arrays.stream(glyphs).map(glyph -> glyph.split("/")).toArray(String[][]::new);
        int height = letters[0].length;
        String[] lines = new String[(height + 1) / 2];
        for (int row = 0; row < height; row += 2) {
            StringBuilder line = new StringBuilder();
            for (int letter = 0; letter < letters.length; letter++) {
                if (letter > 0) { line.append(' '); }
                for (int column = 0; column < letters[letter][row].length(); column++) {
                    boolean upper = letters[letter][row].charAt(column) == '1';
                    boolean lower = row + 1 < height && letters[letter][row + 1].charAt(column) == '1';
                    line.append(pixel(upper, lower));
                }
            }
            lines[row / 2] = line.toString();
        }
        return lines;
    }

    private static char pixel(boolean upper, boolean lower) {
        return upper ? (lower ? '█' : '▀') : (lower ? '▄' : ' ');
    }

    static String brandLine(ConsoleIO io, int line) {
        return switch (line) {
            case 0 -> io.strong(brandText(0));
            case 1 -> brandText(1);
            case 2 -> io.accent(brandText(2));
            case 3 -> io.muted(brandText(3));
            default -> throw new IllegalArgumentException("标题行超出范围");
        };
    }

    private static String brandText(int line) {
        return switch (line) {
            case 0 -> "CampusLoop";
            case 1 -> "校园二手交易";
            case 2 -> "让闲置，重新出发。";
            case 3 -> "发布 · 匹配 · 交易 · 留痕";
            default -> throw new IllegalArgumentException("标题行超出范围");
        };
    }

    private static void note(ConsoleIO io, String text) {
        for (String line : TerminalText.wrap(text, io.contentWidth() - 3)) {
            io.println("   " + io.muted(line));
        }
    }

    private static void rewind(ConsoleIO io, int rows) { io.print("\u001b[" + rows + "A\r"); }

    private static boolean pause(int millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
