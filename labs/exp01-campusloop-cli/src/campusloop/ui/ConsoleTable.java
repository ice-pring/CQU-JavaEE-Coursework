package campusloop.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 等宽终端表格：按中文显示列宽对齐，完整折行；窄终端自动改用纵向字段。 */
public final class ConsoleTable {
    public record Column(String title, int width, boolean rightAligned) {
        public Column {
            if (width < 2) { throw new IllegalArgumentException("列宽至少为2"); }
        }
    }

    private final ConsoleIO io;
    private final List<Column> columns;
    private final int width;
    private final boolean stacked;

    public ConsoleTable(ConsoleIO io, Column... columns) {
        this.io = io;
        this.columns = List.of(columns);
        width = this.columns.stream().mapToInt(Column::width).sum() + Math.max(0, columns.length - 1) * 2;
        stacked = width + 2 > io.contentWidth();
    }

    public void header() {
        if (stacked) { return; }
        io.println(io.muted("  " + line(columns.stream().map(Column::title).toList())));
        io.println(io.muted("  " + "─".repeat(width)));
    }

    public void row(String... values) {
        if (values.length != columns.size()) { throw new IllegalArgumentException("表格列数不匹配"); }
        if (stacked) {
            for (int i = 0; i < values.length; i++) { io.field(columns.get(i).title(), values[i]); }
            return;
        }
        List<List<String>> wrapped = new ArrayList<>();
        int height = 1;
        for (int i = 0; i < values.length; i++) {
            List<String> parts = TerminalText.wrap(values[i] == null ? "" : values[i], columns.get(i).width());
            wrapped.add(parts);
            height = Math.max(height, parts.size());
        }
        for (int row = 0; row < height; row++) {
            List<String> cells = new ArrayList<>();
            for (List<String> parts : wrapped) { cells.add(row < parts.size() ? parts.get(row) : ""); }
            String text = line(cells);
            // 只给选择编号着色；业务文本保持清晰，长标题不会被省略号截断。
            String first = text.substring(0, pad(cells.get(0), columns.get(0)).length());
            io.println("  " + io.accent(first) + text.substring(first.length()));
        }
    }

    public void note(String value, boolean warning) {
        for (String text : TerminalText.wrap(value, Math.max(12, io.contentWidth() - 7))) {
            io.println("       " + (warning ? io.warning(text) : io.muted(text)));
        }
    }

    public void footer() {
        io.println(io.muted("  " + "─".repeat(Math.min(width, io.contentWidth() - 2))));
    }

    /** 商品组之间使用低对比细虚线，避免与表头、表尾实线争夺注意力。 */
    public void separator() {
        io.println(io.muted("  " + "┄".repeat(Math.min(width, io.contentWidth() - 2))));
    }

    private String line(List<String> values) {
        String[] cells = new String[columns.size()];
        for (int i = 0; i < cells.length; i++) { cells[i] = pad(values.get(i), columns.get(i)); }
        return String.join("  ", Arrays.asList(cells));
    }

    private static String pad(String value, Column column) {
        String safe = TerminalText.clean(value);
        String spaces = " ".repeat(Math.max(0, column.width() - TerminalText.width(safe)));
        return column.rightAligned() ? spaces + safe : safe + spaces;
    }
}
