package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.Capability;
import campusloop.domain.Listing;
import campusloop.domain.Order;
import campusloop.domain.OrderStatus;
import campusloop.domain.Review;
import campusloop.domain.Texts;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;
import campusloop.service.dto.RatingSummary;
import campusloop.service.dto.ReviewView;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 评价服务：买家评价、商品与卖家评价查看、管理员隐藏违规内容。
 *
 * <p>规则：只有已完成订单的买家可以评价、每个订单最多一条、评分 1–5。
 * 隐藏只改变可见性并记录原因，不删除原文，可见评价的评分汇总随之重算。
 */
public final class ReviewService extends BaseService {

    ReviewService(DataStore store, Clock clock) {
        super(store, clock);
    }

    /** 买家对已完成订单提交评价。 */
    public ReviewView submit(AuthenticatedSession session, String orderId, int rating, String content) {
        WorkCopy work = store.beginWorkCopy();
        User actor = requireActor(work, session);
        Order order = requireOrder(work, orderId);
        requireSameUser(order.buyerId(), actor.id(), "只有本订单的买家可以评价");
        if (order.status() != OrderStatus.COMPLETED) {
            throw new BusinessRuleException("订单当前状态为「" + order.status().label() + "」，只有已完成订单可以评价");
        }
        if (rating < 1 || rating > 5) {
            throw new ValidationException("评分必须在 1 到 5 之间");
        }
        boolean alreadyReviewed = work.reviews()
                .findFirst(review -> review.orderId().equals(orderId))
                .isPresent();
        if (alreadyReviewed) {
            throw new BusinessRuleException("订单 " + orderId + " 已经评价过，每个订单只能评价一次");
        }
        String reviewId = work.nextReviewId();
        Review review = validateInput(() -> Review.create(reviewId, order.id(), order.buyerId(),
                order.sellerId(), rating, content, now()));
        work.saveReview(review);
        recordReviewEvent(work, actor.id(), AuditAction.CREATE_REVIEW, review, null,
                review.visibility().label(), "买家给出 " + rating + " 星评价");
        commit(work);
        return ReviewView.of(review, actor.displayName());
    }

    /** 某个卖家的可见评价。没有评价时返回空列表，界面显示「暂无评价」。 */
    public List<ReviewView> visibleReviewsOfSeller(String sellerId) {
        readUser(sellerId);
        return toViews(store.reviews().findAllBy(review ->
                review.sellerId().equals(sellerId) && review.isVisible()));
    }

    /** 某个订单的评价（含已隐藏的评价，用于判断是否已经评价过）。权限跟随订单。 */
    public Optional<ReviewView> reviewOfOrder(AuthenticatedSession session, String orderId) {
        User actor = requireActor(session);
        Order order = readOrder(orderId);
        if (!actor.hasCapability(Capability.ADMIN)
                && !actor.id().equals(order.buyerId())
                && !actor.id().equals(order.sellerId())) {
            throw new AuthorizationException("只能查看自己参与的订单评价");
        }
        return store.reviews().findFirst(review -> review.orderId().equals(orderId))
                .map(review -> ReviewView.of(review, displayNameOf(review.buyerId())));
    }

    /** 某件商品下所有已完成订单的可见评价（通过订单回溯到商品）。 */
    public List<ReviewView> visibleReviewsOfListing(String listingId) {
        Listing listing = readListing(listingId);
        Set<String> orderIds = store.orders().findAllBy(order -> order.listingId().equals(listing.id()))
                .stream()
                .map(Order::id)
                .collect(Collectors.toSet());
        return toViews(store.reviews().findAllBy(review ->
                review.isVisible() && orderIds.contains(review.orderId())));
    }

    /** 卖家评分汇总（只统计可见评价）。 */
    public RatingSummary ratingSummary(String sellerId) {
        readUser(sellerId);
        List<Review> visible = store.reviews().findAllBy(review ->
                review.sellerId().equals(sellerId) && review.isVisible());
        if (visible.isEmpty()) {
            return RatingSummary.empty(sellerId);
        }
        int total = visible.stream().mapToInt(Review::rating).sum();
        BigDecimal average = BigDecimal.valueOf(total)
                .divide(BigDecimal.valueOf(visible.size()), 2, RoundingMode.HALF_UP);
        return RatingSummary.of(sellerId, visible.size(), average);
    }

    /** 管理员查看全部评价（含已隐藏），用于处理违规内容。 */
    public List<ReviewView> allReviews(AuthenticatedSession session) {
        requireAdmin(session, "查看全部评价");
        return toViews(store.reviews().findAll());
    }

    /** 管理员隐藏违规评价，必须填写原因。 */
    public ReviewView hide(AuthenticatedSession session, String reviewId, String reason) {
        WorkCopy work = store.beginWorkCopy();
        User admin = requireAdmin(work, session, "隐藏评价");
        String normalizedReason = validateInput(() -> Texts.requireNonBlank(reason, "隐藏原因", Texts.REASON_MAX));
        Review review = requireReview(work, reviewId);
        if (!review.isVisible()) {
            throw new BusinessRuleException("评价 " + reviewId + " 已经处于隐藏状态");
        }
        String fromState = review.visibility().label();
        applyRule(() -> review.hide());
        work.saveReview(review);
        recordReviewEvent(work, admin.id(), AuditAction.HIDE_REVIEW, review, fromState,
                review.visibility().label(), normalizedReason);
        commit(work);
        return ReviewView.of(review, displayNameOf(review.buyerId()));
    }

    private List<ReviewView> toViews(List<Review> reviews) {
        List<Review> sorted = new ArrayList<>(reviews);
        sorted.sort(Comparator.comparing(Review::id));
        List<ReviewView> views = new ArrayList<>(sorted.size());
        for (Review review : sorted) {
            views.add(ReviewView.of(review, displayNameOf(review.buyerId())));
        }
        return List.copyOf(views);
    }
}
