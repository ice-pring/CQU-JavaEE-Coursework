package campusloop.service.check;

import campusloop.service.dto.CheckItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 组合结点：递归执行子组与叶子，按声明顺序汇总；结构创建后不可修改。 */
public final class CheckGroup implements CheckNode {
    private final String name;
    private final List<CheckNode> children;

    public CheckGroup(String name, CheckNode... children) {
        this.name = Objects.requireNonNull(name);
        this.children = List.of(children);
    }
    @Override public String name() { return name; }
    public List<CheckNode> children() { return children; }
    @Override public List<CheckItem> evaluate() {
        List<CheckItem> result = new ArrayList<>();
        for (CheckNode child : children) { result.addAll(child.evaluate()); }
        return List.copyOf(result);
    }
}
