package campusloop.domain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 商品状态与允许的状态迁移（见 PLAN 5.1）。
 *
 * <p>迁移表以数据形式集中在这里，是商品状态机的唯一来源：
 * <pre>
 * 发布          [*]            -> PENDING_REVIEW
 * 管理员批准     PENDING_REVIEW -> AVAILABLE
 * 拒绝/卖家撤回  PENDING_REVIEW -> WITHDRAWN
 * 创建订单       AVAILABLE      -> RESERVED
 * 下架/冻结下架  AVAILABLE      -> WITHDRAWN
 * 重新提交       WITHDRAWN      -> PENDING_REVIEW
 * 取消且卖家正常 RESERVED       -> AVAILABLE
 * 取消且卖家冻结 RESERVED       -> WITHDRAWN
 * 买家确认完成   RESERVED       -> SOLD
 * </pre>
 *
 * <p>这里只是枚举与迁移判断，不要当作 GoF State 模式写进报告。
 */
public enum ListingStatus {

    PENDING_REVIEW("待审核"),
    AVAILABLE("可售"),
    RESERVED("已预订"),
    SOLD("已售"),
    WITHDRAWN("已下架");

    private static final Map<ListingStatus, Set<ListingStatus>> ALLOWED = buildAllowed();

    private final String label;

    ListingStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 当前状态是否允许迁移到目标状态。 */
    public boolean canTransitionTo(ListingStatus target) {
        return allowedTargets().contains(target);
    }

    /** 当前状态允许迁移到的只读集合。 */
    public Set<ListingStatus> allowedTargets() {
        return ALLOWED.getOrDefault(this, Set.of());
    }

    private static Map<ListingStatus, Set<ListingStatus>> buildAllowed() {
        Map<ListingStatus, Set<ListingStatus>> map = new EnumMap<>(ListingStatus.class);
        // 使用 EnumSet 保持枚举声明顺序，再包一层只读视图，避免调用方拿到可变集合。
        map.put(PENDING_REVIEW, Collections.unmodifiableSet(EnumSet.of(AVAILABLE, WITHDRAWN)));
        map.put(AVAILABLE, Collections.unmodifiableSet(EnumSet.of(RESERVED, WITHDRAWN)));
        map.put(RESERVED, Collections.unmodifiableSet(EnumSet.of(AVAILABLE, WITHDRAWN, SOLD)));
        map.put(WITHDRAWN, Collections.unmodifiableSet(EnumSet.of(PENDING_REVIEW)));
        map.put(SOLD, Collections.unmodifiableSet(EnumSet.noneOf(ListingStatus.class)));
        return Collections.unmodifiableMap(map);
    }
}
