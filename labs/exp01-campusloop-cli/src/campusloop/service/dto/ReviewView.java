package campusloop.service.dto;

import campusloop.domain.Review;
import campusloop.domain.ReviewVisibility;

/** 评价的只读展示对象。 */
public record ReviewView(String id,
                         String orderId,
                         String buyerId,
                         String buyerName,
                         String sellerId,
                         int rating,
                         String content,
                         ReviewVisibility visibility,
                         String createdText) {

    public static ReviewView of(Review review, String buyerName) {
        return new ReviewView(
                review.id(),
                review.orderId(),
                review.buyerId(),
                buyerName,
                review.sellerId(),
                review.rating(),
                review.content(),
                review.visibility(),
                TimeText.format(review.createdAt()));
    }

    public String visibilityLabel() {
        return visibility.label();
    }

    public String ratingStars() {
        return "★".repeat(rating) + "☆".repeat(Math.max(0, 5 - rating));
    }
}
