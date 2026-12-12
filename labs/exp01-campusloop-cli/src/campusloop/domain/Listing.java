package campusloop.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * 商品（挂牌）。每件商品只有一件实物，因此不做库存字段。
 *
 * <p>设计要点：
 * <ul>
 *   <li>无公共 setter，内容只能通过 {@link #applyContentEdit}（且只在已下架状态）修改；</li>
 *   <li>{@code version} 只表示<b>内容版本</b>：标题、类别、价格、成色、缺陷声明、交接地点变化时递增；
 *       审核、下单、取消、成交与预订绑定变化<b>不</b>递增；</li>
 *   <li>卖方身份由 {@link #sellerId()} 固定，所有卖家操作由服务层校验所属人；</li>
 *   <li>状态迁移通过显式方法完成，非法迁移抛 {@link IllegalStateException}，不出现半次修改。</li>
 * </ul>
 */
public final class Listing implements Identifiable {

    private final String id;
    private final String sellerId;
    private final Instant createdAt;

    private String title;
    private String category;
    private BigDecimal price;
    private ConditionGrade condition;
    private boolean hasDefect;
    private String defectDescription;
    private String pickupPoint;

    private ListingStatus status;
    private int version;
    private String reservedOrderId;

    private Listing(String id,
                    String sellerId,
                    String title,
                    String category,
                    BigDecimal price,
                    ConditionGrade condition,
                    boolean hasDefect,
                    String defectDescription,
                    String pickupPoint,
                    Instant createdAt) {
        this.id = Texts.requireNonBlank(id, "商品ID", Texts.ID_MAX);
        this.sellerId = Texts.requireNonBlank(sellerId, "卖家ID", Texts.ID_MAX);
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        applyContent(title, category, price, condition, hasDefect, defectDescription, pickupPoint);
        this.status = ListingStatus.PENDING_REVIEW;
        this.version = 1;
        this.reservedOrderId = null;
    }

    /**
     * 发布一件新商品：初始状态为待审核，内容版本为 1。
     *
     * @throws IllegalArgumentException 任一字段非法（空标题、非法价格、声明有缺陷但说明为空等）
     */
    public static Listing publishNew(String id,
                                     String sellerId,
                                     String title,
                                     String category,
                                     BigDecimal price,
                                     ConditionGrade condition,
                                     boolean hasDefect,
                                     String defectDescription,
                                     String pickupPoint,
                                     Instant createdAt) {
        return new Listing(id, sellerId, title, category, price, condition,
                hasDefect, defectDescription, pickupPoint, createdAt);
    }

    @Override
    public String id() {
        return id;
    }

    public String sellerId() {
        return sellerId;
    }

    public String title() {
        return title;
    }

    public String category() {
        return category;
    }

    public BigDecimal price() {
        return price;
    }

    public ConditionGrade condition() {
        return condition;
    }

    public boolean hasDefect() {
        return hasDefect;
    }

    /** 卖家填写的缺陷描述；声明无已知缺陷时为空字符串。 */
    public String defectDescription() {
        return defectDescription;
    }

    /** 面向买家的缺陷声明文案：有缺陷时给出描述，否则固定显示「卖家声明无已知缺陷」。 */
    public String defectDisclosure() {
        return hasDefect ? defectDescription : "卖家声明无已知缺陷";
    }

    public String pickupPoint() {
        return pickupPoint;
    }

    public ListingStatus status() {
        return status;
    }

    /** 内容版本，从 1 开始；只在内容变化时递增。 */
    public int version() {
        return version;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Optional<String> reservedOrderId() {
        return Optional.ofNullable(reservedOrderId);
    }

    /** 是否处于「可创建订单」的状态。 */
    public boolean isPurchasable() {
        return status == ListingStatus.AVAILABLE;
    }

    /** 是否已被某个未终结订单占用。 */
    public boolean isReserved() {
        return status == ListingStatus.RESERVED;
    }

    // ------------------------------------------------------------------
    // 状态迁移：每个方法表达一个业务动作，非法迁移直接抛异常
    // ------------------------------------------------------------------

    /**
     * 管理员审核通过：PENDING_REVIEW -> AVAILABLE。
     *
     * <p>注意：AVAILABLE 是多个迁移的目标（审核通过、取消后释放），因此这里必须额外检查前驱状态，
     * 不能只依赖迁移表，否则已预订商品也会被「审核通过」。
     */
    public void approve() {
        requireStatus(ListingStatus.PENDING_REVIEW, "审核通过");
        transitionTo(ListingStatus.AVAILABLE);
    }

    /** 下架/撤回/审核拒绝/冻结强制下架：-> WITHDRAWN，并清除预订绑定。 */
    public void withdraw() {
        transitionTo(ListingStatus.WITHDRAWN);
        reservedOrderId = null;
    }

    /** 卖家重新提交审核：WITHDRAWN -> PENDING_REVIEW，不改变内容版本。 */
    public void resubmitForReview() {
        transitionTo(ListingStatus.PENDING_REVIEW);
    }

    /** 创建订单时占用商品：AVAILABLE -> RESERVED，并绑定订单 ID。 */
    public void reserve(String orderId) {
        String normalized = Texts.requireNonBlank(orderId, "订单ID", Texts.ID_MAX);
        transitionTo(ListingStatus.RESERVED);
        reservedOrderId = normalized;
    }

    /** 交付前取消且卖家账号正常：RESERVED -> AVAILABLE，并清除预订绑定。 */
    public void releaseReservation() {
        requireStatus(ListingStatus.RESERVED, "释放预订");
        transitionTo(ListingStatus.AVAILABLE);
        reservedOrderId = null;
    }

    /** 买家确认完成：RESERVED -> SOLD，并清除预订绑定。 */
    public void markSold() {
        transitionTo(ListingStatus.SOLD);
        reservedOrderId = null;
    }

    /**
     * 修改商品内容。只允许在已下架状态进行；修改成功后内容版本递增，需要重新提交审核。
     *
     * @throws IllegalStateException 当前状态不是 WITHDRAWN
     * @throws IllegalArgumentException 新内容非法
     */
    public void applyContentEdit(String title,
                                 String category,
                                 BigDecimal price,
                                 ConditionGrade condition,
                                 boolean hasDefect,
                                 String defectDescription,
                                 String pickupPoint) {
        if (status != ListingStatus.WITHDRAWN) {
            throw new IllegalStateException("只有已下架商品可以编辑，当前状态：" + status.label());
        }
        applyContent(title, category, price, condition, hasDefect, defectDescription, pickupPoint);
        version++;
    }

    /**
     * 生成一份独立的深拷贝，供仓储的工作副本使用。
     *
     * <p>工作副本必须持有真正的副本：只复制 Map 而继续修改共享实体会污染原始状态，
     * 那样「提交失败不产生部分变更」就无从保证。
     */
    public Listing deepCopy() {
        Listing copy = new Listing(id, sellerId, title, category, price, condition,
                hasDefect, defectDescription, pickupPoint, createdAt);
        copy.status = this.status;
        copy.version = this.version;
        copy.reservedOrderId = this.reservedOrderId;
        return copy;
    }

    private void transitionTo(ListingStatus target) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalStateException("商品 " + id + " 不能从「" + status.label()
                    + "」变更为「" + target.label() + "」");
        }
        status = target;
    }

    /** 某些动作要求确定的前驱状态，因为同一个目标状态可能由多个动作到达。 */
    private void requireStatus(ListingStatus expected, String actionLabel) {
        if (status != expected) {
            throw new IllegalStateException("只有「" + expected.label() + "」商品可以" + actionLabel
                    + "，当前状态：" + status.label());
        }
    }

    /** 校验并写入内容字段，不触碰状态与版本。 */
    private void applyContent(String title,
                              String category,
                              BigDecimal price,
                              ConditionGrade condition,
                              boolean hasDefect,
                              String defectDescription,
                              String pickupPoint) {
        this.title = Texts.requireNonBlank(title, "标题", Texts.TITLE_MAX);
        this.category = Texts.requireNonBlank(category, "类别", Texts.CATEGORY_MAX);
        this.price = MoneyRules.requirePrice(price);
        this.condition = Objects.requireNonNull(condition, "成色不能为空");
        this.hasDefect = hasDefect;
        // 声明有缺陷时说明必填；声明无缺陷时不保存任何缺陷描述，展示由 defectDisclosure() 兜底。
        this.defectDescription = hasDefect
                ? Texts.requireNonBlank(defectDescription, "缺陷说明", Texts.DEFECT_MAX)
                : "";
        this.pickupPoint = Texts.requireNonBlank(pickupPoint, "交接地点", Texts.PICKUP_MAX);
    }

    @Override
    public String toString() {
        return "Listing[" + id + " " + title + " " + status.label() + " v" + version + "]";
    }
}
