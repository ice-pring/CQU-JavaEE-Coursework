package campusloop.service.check;

import campusloop.service.dto.CheckItem;
import java.util.List;

/** 组合模式的统一构件：叶子规则与嵌套规则组使用同一执行接口。 */
public interface CheckNode {
    String name();
    List<CheckItem> evaluate();
}
