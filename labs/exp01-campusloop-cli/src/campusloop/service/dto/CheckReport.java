package campusloop.service.dto;

import java.util.List;

/**
 * 一致性检查报告。
 *
 * <p>检查只读取数据、只报告结果，**不会**为了让检查通过而修改任何历史记录。
 */
public record CheckReport(List<CheckItem> items, PlatformSummary summary) {

    public CheckReport {
        items = List.copyOf(items);
    }

    public int passedCount() {
        return (int) items.stream().filter(CheckItem::passed).count();
    }

    public int failedCount() {
        return items.size() - passedCount();
    }

    public boolean allPassed() {
        return failedCount() == 0;
    }

    public List<CheckItem> failures() {
        return items.stream().filter(item -> !item.passed()).toList();
    }

    public String headline() {
        return "检查项 " + items.size() + " 个：通过 " + passedCount() + "，失败 " + failedCount();
    }
}
