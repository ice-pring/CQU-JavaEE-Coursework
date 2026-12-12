package campusloop.ui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** 可选的图片式启动展示；只读预编码资源，业务运行仍只依赖 java.base。 */
final class SixelStartup {
    static final int WIDTH = 208;
    static final int HEIGHT = 258;
    static final int FRAME_COUNT = 21;
    private static final String ESC = "\u001b";
    private static final int MAX_FRAME_BYTES = 256 * 1024;

    record CellSize(int width, int height) { }
    record Layout(int rows, int labelColumn, int labelRow, boolean wide) { }

    private SixelStartup() { }

    static Optional<CellSize> cells(Map<String, String> environment) {
        if (!"1".equals(environment.get("CAMPUSLOOP_SIXEL"))) { return Optional.empty(); }
        try {
            int width = Integer.parseInt(environment.getOrDefault("CAMPUSLOOP_CELL_WIDTH", "0"));
            int height = Integer.parseInt(environment.getOrDefault("CAMPUSLOOP_CELL_HEIGHT", "0"));
            return width >= 4 && width <= 100 && height >= 8 && height <= 100
                    ? Optional.of(new CellSize(width, height)) : Optional.empty();
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    static Optional<Layout> layout(CellSize cell, int columns, int terminalRows) {
        int pictureColumns = (WIDTH + cell.width() - 1) / cell.width();
        int pictureRows = (HEIGHT + cell.height() - 1) / cell.height();
        int rows = Math.max(10, pictureRows);
        if (pictureColumns + 6 > columns || rows + 5 > terminalRows) { return Optional.empty(); }
        int labelColumn = 3 + pictureColumns + 4;
        boolean wide = labelColumn + 26 <= columns;
        return Optional.of(new Layout(rows, labelColumn, Math.max(0, (rows - 8) / 2), wide));
    }

    static Optional<List<String>> readFrames(Function<String, InputStream> source) {
        List<String> frames = new ArrayList<>();
        for (int index = 0; index < FRAME_COUNT; index++) {
            String name = "startup/frame-" + (index < 10 ? "0" : "") + index + ".six";
            try (InputStream input = source.apply(name)) {
                if (input == null) { return Optional.empty(); }
                byte[] bytes = input.readNBytes(MAX_FRAME_BYTES + 1);
                if (bytes.length > MAX_FRAME_BYTES) { return Optional.empty(); }
                String frame = new String(bytes, StandardCharsets.US_ASCII);
                String header = ESC + "P0;0;0q\"1;1;" + WIDTH + ";" + HEIGHT;
                if (!frame.startsWith(header + "#") || !frame.endsWith(ESC + "\\")) { return Optional.empty(); }
                for (int offset = 1; offset < frame.length() - 2; offset++) {
                    char character = frame.charAt(offset);
                    if (character < 32 || character > 126) { return Optional.empty(); }
                }
                frames.add(frame);
            } catch (IOException error) {
                return Optional.empty();
            }
        }
        return Optional.of(List.copyOf(frames));
    }

    /** 所有能力、空间与资源先检查，再写入任何图片控制序列。 */
    static boolean show(ConsoleIO io) {
        Optional<CellSize> cell = io.graphicsCells();
        if (cell.isEmpty()) { return false; }
        Optional<Layout> plan = layout(cell.get(), io.contentWidth(), io.terminalRows());
        if (plan.isEmpty()) { return false; }
        Optional<List<String>> loaded = readFrames(SixelStartup.class::getResourceAsStream);
        if (loaded.isEmpty()) { return false; }
        Layout layout = plan.get();
        List<String> frames = loaded.get();
        // 先为整幅图留出行数，滚动发生在保存锚点之前，动画期间不向上漂移。
        io.print(System.lineSeparator().repeat(layout.rows()));
        io.print(ESC + "[" + layout.rows() + "A\r" + ESC + "7");
        boolean animate = io.animationsEnabled() && !Thread.currentThread().isInterrupted();
        int lastDrawn = -1;
        try {
            lastDrawn = animate ? 0 : FRAME_COUNT - 1;
            draw(io, frames.get(lastDrawn));
            if (animate) {
                for (int index = 1; index < FRAME_COUNT; index++) {
                    // 末段缩短停留，最终展开帧之后直接显现字标。
                    if (!pause(index == 1 ? 300 : index >= FRAME_COUNT - 5 ? 12 : 30)) { break; }
                    draw(io, frames.get(index));
                    lastDrawn = index;
                }
            }
            if (lastDrawn != FRAME_COUNT - 1) {
                draw(io, frames.get(FRAME_COUNT - 1));
                lastDrawn = FRAME_COUNT - 1;
            }
            if (layout.wide()) {
                if (animate && !Thread.currentThread().isInterrupted()) {
                    StartupScreen.animateBrand(io, io.contentWidth() - layout.labelColumn(), layout.rows(),
                            block -> labels(io, layout, block));
                } else {
                    labels(io, layout, StartupScreen.brandBlock(io,
                            io.contentWidth() - layout.labelColumn(), layout.rows()));
                }
            }
        } finally {
            // 中断也落在完整的最终姿态，并把菜单锚定到图片下方。
            if (lastDrawn != FRAME_COUNT - 1) { draw(io, frames.get(FRAME_COUNT - 1)); }
            if (layout.wide()) {
                labels(io, layout, StartupScreen.brandBlock(io,
                        io.contentWidth() - layout.labelColumn(), layout.rows()));
            }
            io.print(ESC + "8" + ESC + "[" + layout.rows() + "B\r");
        }
        if (!layout.wide()) {
            io.blank();
            StartupScreen.stackedBrand(io);
        }
        return true;
    }

    private static void draw(ConsoleIO io, String frame) { io.print(ESC + "8   " + frame); }

    private static void labels(ConsoleIO io, Layout layout, String[] labels) {
        int firstRow = labels.length == 8 ? layout.labelRow() : Math.max(0, (layout.rows() - labels.length) / 2);
        for (int line = 0; line < labels.length; line++) {
            if (labels[line].isEmpty()) { continue; }
            int row = firstRow + line;
            io.print(ESC + "8" + (row > 0 ? ESC + "[" + row + "B" : "")
                    + ESC + "[" + (layout.labelColumn() + 1) + "G" + labels[line]);
        }
    }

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
