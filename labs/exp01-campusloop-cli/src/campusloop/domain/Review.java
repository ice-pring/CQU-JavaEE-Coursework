package campusloop.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 买家对已完成订单的评价。
 *
 * <p>规则：每个订单最多一条买家评价、评分 1 至 5、买家不能给自己成交刷评。
 * 前两条由「订单已完成」与仓储唯一性在服务层保证；这里保证评分范围与内容长度。
 * 隐藏只改变可见性，不删除原文。
 */
public final class Review implements Identifiable {

    private final String id;
    private final String orderId;
    private final String buyerId;
    private final String sellerId;
    private final int rating;
    private final String content;
    private final Instant createdAt;

    private ReviewVisibility visibility;

    private Review(String id, String orderId, String buyerId, String sellerId,
                   int rating, String content, Instant createdAt) {
        this.id = Texts.requireNonBlank(id, "评价ID", Texts.ID_MAX);
        this.orderId = Texts.requireNonBlank(orderId, "订单ID", Texts.ID_MAX);
        this.buyerId = Texts.requireNonBlank(buyerId, "买家ID", Texts.ID_MAX);
        this.sellerId = Texts.requireNonBlank(sellerId, "卖家ID", Texts.ID_MAX);
        if (rating < 1 || rating > 5) {
            throw new IllegalArgumentException("评分必须在 1 到 5 之间");
        }
        this.rating = rating;
        this.content = Texts.optionalTrimmed(content, "评价内容", Texts.REVIEW_MAX);
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.visibility = ReviewVisibility.VISIBLE;
    }

    /**
     * 创建一条评价。调用方必须先确认订单已完成、且操作者就是该订单买家、且尚未评价过。
     *
     * @throws IllegalArgumentException 评分越界或内容超长
     */
    public static Review create(String id, String orderId, String buyerId, String sellerId,
                                int rating, String content, Instant now) {
        return new Review(id, orderId, buyerId, sellerId, rating, content, now);
    }

    @Override
    public String id() {
        return id;
    }

    public String orderId() {
        return orderId;
    }

    public String buyerId() {
        return buyerId;
    }

    public String sellerId() {
        return sellerId;
    }

    public int rating() {
        return rating;
    }

    public String content() {
        return content;
    }

    public ReviewVisibility visibility() {
        return visibility;
    }

    public boolean isVisible() {
        return visibility == ReviewVisibility.VISIBLE;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** 生成一份独立的深拷贝，供仓储的工作副本使用。 */
    public Review deepCopy() {
        Review copy = new Review(id, orderId, buyerId, sellerId, rating, content, createdAt);
        copy.visibility = this.visibility;
        return copy;
    }

    /** 管理员隐藏违规评价。只改可见性，不删除原文；原因记入审计事件。 */
    public void hide() {
        visibility = ReviewVisibility.HIDDEN;
    }

    @Override
    public String toString() {
        return "Review[" + id + " 订单=" + orderId + " " + rating + "星 " + visibility.label() + "]";
    }
}
