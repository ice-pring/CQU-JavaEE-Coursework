package campusloop.service.check;

import campusloop.service.dto.CheckItem;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** 叶子：只执行一条只读规则，不修改被检查的数据。 */
public final class CheckRule implements CheckNode {
    private final String name;
    private final Supplier<CheckItem> rule;

    public CheckRule(String name, Supplier<CheckItem> rule) {
        this.name = Objects.requireNonNull(name);
        this.rule = Objects.requireNonNull(rule);
    }
    @Override public String name() { return name; }
    @Override public List<CheckItem> evaluate() { return List.of(rule.get()); }
}
