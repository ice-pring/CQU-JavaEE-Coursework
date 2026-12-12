package campusloop.ui;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;

/** 分页和选择合成一个交互：不必翻完全部记录即可按序号或ID选择，0始终返回。 */
public final class PagedSelector {
    private final ConsoleIO io;
    private final int pageSize;

    public PagedSelector(ConsoleIO io, int pageSize) {
        this.io = io;
        if (pageSize < 1) { throw new IllegalArgumentException("分页大小必须为正数"); }
        this.pageSize = pageSize;
    }

    public Optional<Integer> select(int count, int maxChoice, Map<String, Integer> aliases,
                                    BiConsumer<Integer, Integer> renderPage, Runnable renderActions, String prompt) {
        int start = 0;
        Map<String, Integer> ids = Map.copyOf(aliases);
        while (!io.isInputClosed()) {
            int end = Math.min(start + pageSize, count);
            if (count > 0) { renderPage.accept(start, end); }
            if (count > pageSize) {
                io.hint(io.muted("第 " + (start / pageSize + 1) + " / " + ((count + pageSize - 1) / pageSize)
                        + " 页 · 本页 " + (end - start) + " 条，剩余 " + (count - end) + " 条"));
            }
            renderActions.run();
            while (!io.isInputClosed()) {
                String controls = count > pageSize ? "（回车下一页 / p上一页 / 0返回）：" : "（0或回车返回）：";
                String raw = io.readRaw(prompt + controls);
                if (raw == null || raw.equals("0") || raw.equalsIgnoreCase("/back")) { return Optional.empty(); }
                if (raw.isEmpty() || raw.equalsIgnoreCase("n")) {
                    if (end < count) { start = end; break; }
                    if (raw.isEmpty()) { return Optional.empty(); }
                    io.info("已经是最后一页，可直接输入记录编号或 ID。");
                    continue;
                }
                if (raw.equalsIgnoreCase("p")) {
                    if (start > 0) { start = Math.max(0, start - pageSize); break; }
                    io.info("已经是第一页。");
                    continue;
                }
                Integer selected = ids.get(raw.toUpperCase(Locale.ROOT));
                if (selected == null) {
                    try { selected = Integer.valueOf(raw); }
                    catch (NumberFormatException ignored) { }
                }
                if (selected != null && selected >= 1 && selected <= maxChoice) { return Optional.of(selected); }
                io.failure("请输入有效序号或记录 ID；0 返回，p 返回上一页。");
            }
        }
        return Optional.empty();
    }
}
