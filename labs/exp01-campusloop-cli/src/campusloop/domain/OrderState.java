package campusloop.domain;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/** 状态模式：当前状态对象决定动作是否受理以及迁移目标。具体状态是不可变的。 */
public interface OrderState {
    OrderStatus status();

    Optional<OrderStatus> next(OrderAction action);

    /** 图、校验与状态对象共用一份规则，不另维护迁移表。 */
    default Set<OrderStatus> allowedTargets() {
        EnumSet<OrderStatus> targets = EnumSet.noneOf(OrderStatus.class);
        Arrays.stream(OrderAction.values()).map(this::next).flatMap(Optional::stream).forEach(targets::add);
        return Collections.unmodifiableSet(targets);
    }
}
