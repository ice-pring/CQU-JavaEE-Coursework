package campusloop.service;

import campusloop.domain.Listing;
import campusloop.domain.MoneyRules;
import campusloop.policy.MatchCriteria;
import campusloop.policy.MatchScore;
import campusloop.policy.MatchScorer;
import campusloop.policy.RankingPolicy;
import campusloop.repository.DataStore;
import campusloop.service.dto.ListingView;
import campusloop.service.dto.MatchQuery;
import campusloop.service.dto.MatchResult;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 可解释匹配服务（核心特色一）。
 *
 * <p>流程与 PLAN 6.1 一致：先做硬过滤，再按策略打分排序，最后返回总分与分项贡献。
 * <ul>
 *   <li>硬过滤：状态可售、卖家正常、非本人商品（已登录时），再按类别、预算上限、
 *       最低成色、是否排除已知缺陷与关键字包含匹配过滤；</li>
 *   <li>打分：权重由 {@link RankingPolicy} 提供，算法集中在 {@link MatchScorer}；
 *       未输入的偏好会被去掉并按有效权重重新归一化；</li>
 *   <li>排序：用**未展示舍入**的总分降序，同分按价格升序、商品 ID 升序，保证结果稳定。</li>
 * </ul>
 *
 * <p>这个分数是用户偏好排序规则，不代表成交概率、商品真实性，也不是机器学习结果。
 */
public final class MatchService extends BaseService {

    MatchService(DataStore store, Clock clock) {
        super(store, clock);
    }

    /**
     * 按条件与策略匹配商品。
     *
     * @param session 当前登录账号；游客传 null（游客只浏览，不会被排除「本人商品」）
     * @param query   原始查询输入，null 视为不做任何限制
     * @param policy  排序策略，不能为空
     * @throws ValidationException 预算不是数字、为 0 或负数等输入错误
     */
    public List<MatchResult> match(AuthenticatedSession session, MatchQuery query, RankingPolicy policy) {
        if (policy == null) {
            throw new ValidationException("请先选择匹配策略");
        }
        MatchQuery effectiveQuery = query == null ? MatchQuery.none() : query;
        MatchCriteria criteria = criteriaOf(effectiveQuery);
        String viewerId = session == null ? null : session.userId();

        List<ScoredListing> scored = new ArrayList<>();
        for (Listing listing : store.listings().findAll()) {
            if (!keep(listing, criteria, viewerId)) {
                continue;
            }
            scored.add(new ScoredListing(listing, MatchScorer.score(listing, criteria, policy)));
        }
        scored.sort(Comparator.<ScoredListing, BigDecimal>comparing(item -> item.score().total(),
                        Comparator.reverseOrder())
                .thenComparing(item -> item.listing().price())
                .thenComparing(item -> item.listing().id()));

        List<MatchResult> results = new ArrayList<>(scored.size());
        for (ScoredListing item : scored) {
            MatchScore score = item.score();
            results.add(new MatchResult(
                    ListingView.of(item.listing(), displayNameOf(item.listing().sellerId())),
                    policy.label(),
                    score.total(),
                    score.totalText(),
                    score.breakdownText(),
                    score.effectiveWeightSum()));
        }
        return List.copyOf(results);
    }

    /** 解析预算文本并组装打分条件。 */
    private MatchCriteria criteriaOf(MatchQuery query) {
        BigDecimal budget = null;
        if (query.budgetText() != null && !query.budgetText().trim().isEmpty()) {
            budget = validateInput(() -> MoneyRules.requirePrice(query.budgetText()));
        }
        return MatchCriteria.of(budget, query.categoryText(), query.keywordText(),
                query.minimumCondition(), query.excludeKnownDefects(), query.preferredPickupPointText());
    }

    /** 硬过滤：不合格的商品不进入打分，避免「下架、待审核、已预订及本人商品」混入结果。 */
    private boolean keep(Listing listing, MatchCriteria criteria, String viewerId) {
        if (!listing.isPurchasable()) {
            return false;
        }
        if (isFrozen(listing.sellerId())) {
            return false;
        }
        if (viewerId != null && listing.sellerId().equals(viewerId)) {
            return false;
        }
        if (criteria.category().isPresent()
                && !listing.category().equalsIgnoreCase(criteria.category().get())) {
            return false;
        }
        if (criteria.budget().isPresent()
                && MoneyRules.compare(listing.price(), criteria.budget().get()) > 0) {
            return false;
        }
        if (criteria.minimumCondition().isPresent()
                && listing.condition().score().compareTo(criteria.minimumCondition().get().score()) < 0) {
            return false;
        }
        if (criteria.excludeKnownDefects() && listing.hasDefect()) {
            return false;
        }
        return criteria.keyword().map(keyword -> matchesKeyword(listing, keyword)).orElse(true);
    }

    private boolean matchesKeyword(Listing listing, String keyword) {
        return listing.title().contains(keyword)
                || listing.category().contains(keyword)
                || listing.pickupPoint().contains(keyword);
    }

    /** 商品与其分数的组合，仅用于本次排序。 */
    private record ScoredListing(Listing listing, MatchScore score) {
    }
}
