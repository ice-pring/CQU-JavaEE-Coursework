package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.Capability;
import campusloop.domain.ConditionGrade;
import campusloop.domain.Listing;
import campusloop.domain.ListingStatus;
import campusloop.domain.MoneyRules;
import campusloop.domain.Texts;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;
import campusloop.service.dto.ListingView;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 商品服务：发布、浏览、本人商品管理，以及管理员的审核、拒绝与平台下架。
 *
 * <p>规则要点（全部在服务层再校验一次，不依赖菜单隐藏）：
 * <ul>
 *   <li>发布、编辑、重新提交审核要求账号正常；编辑只允许在已下架状态，改完必须重新审核；</li>
 *   <li>卖家只能操作自己的商品；已预订、已售商品不能编辑或下架；</li>
 *   <li>管理员直接下架仅限「可售」商品；待审核走审核拒绝；已预订、已售禁止直接下架。</li>
 * </ul>
 */
public final class ListingService extends BaseService {

    ListingService(DataStore store, Clock clock) {
        super(store, clock);
    }

    /** 卖家发布商品，进入待审核。 */
    public ListingView publish(AuthenticatedSession session, String title, String category, String priceText,
                              ConditionGrade condition, boolean hasDefect, String defectDescription,
                              String pickupPoint) {
        WorkCopy work = store.beginWorkCopy();
        User seller = requireActiveActor(work, session, Capability.SELLER, "发布商品");
        BigDecimal price = validateInput(() -> MoneyRules.requirePrice(priceText));
        String listingId = work.nextListingId();
        Listing listing = validateInput(() -> Listing.publishNew(listingId, seller.id(), title, category, price,
                condition, hasDefect, defectDescription, pickupPoint, now()));
        work.saveListing(listing);
        recordListingEvent(work, seller.id(), AuditAction.PUBLISH_LISTING, listing, null,
                listing.status().label(), "卖家发布，等待管理员审核");
        commit(work);
        return ListingView.of(listing, seller.displayName());
    }

    /** 商品详情。 */
    public ListingView detail(String listingId) {
        Listing listing = readListing(listingId);
        return ListingView.of(listing, displayNameOf(listing.sellerId()));
    }

    /** 本人发布的商品（含各种状态）。 */
    public List<ListingView> myListings(AuthenticatedSession session) {
        User actor = requireActor(session);
        List<Listing> own = new ArrayList<>(store.listings()
                .findAllBy(listing -> listing.sellerId().equals(actor.id())));
        own.sort(Comparator.comparing(Listing::id));
        return toViews(own);
    }

    /** 管理员查看全部状态的商品。 */
    public List<ListingView> allListings(AuthenticatedSession session) {
        requireAdmin(session, "查看全部商品");
        List<Listing> all = new ArrayList<>(store.listings().findAll());
        all.sort(Comparator.comparing(Listing::id));
        return toViews(all);
    }

    /**
     * 修改商品内容。仅限本人、仅限已下架状态；修改成功后内容版本递增，必须重新提交审核。
     */
    public ListingView edit(AuthenticatedSession session, String listingId, String title, String category,
                            String priceText, ConditionGrade condition, boolean hasDefect,
                            String defectDescription, String pickupPoint) {
        WorkCopy work = store.beginWorkCopy();
        User actor = requireActiveActor(work, session, Capability.SELLER, "修改商品");
        Listing listing = requireListing(work, listingId);
        requireSameUser(listing.sellerId(), actor.id(), "只有商品所属卖家可以修改该商品");
        if (listing.status() != ListingStatus.WITHDRAWN) {
            throw new BusinessRuleException("只有已下架商品可以编辑，当前状态：" + listing.status().label()
                    + "（待审核商品请先撤回）");
        }
        BigDecimal price = validateInput(() -> MoneyRules.requirePrice(priceText));
        int oldVersion = listing.version();
        applyRule(() -> listing.applyContentEdit(title, category, price, condition,
                hasDefect, defectDescription, pickupPoint));
        work.saveListing(listing);
        recordListingEvent(work, actor.id(), AuditAction.EDIT_LISTING, listing,
                "内容版本 v" + oldVersion, "内容版本 v" + listing.version(),
                "卖家修改商品内容，需重新提交审核");
        commit(work);
        return ListingView.of(listing, actor.displayName());
    }

    /** 卖家撤回待审核商品或下架可售商品。已预订、已售商品不能下架。 */
    public ListingView withdraw(AuthenticatedSession session, String listingId) {
        WorkCopy work = store.beginWorkCopy();
        User actor = requireActiveActor(work, session, Capability.SELLER, "下架商品");
        Listing listing = requireListing(work, listingId);
        requireSameUser(listing.sellerId(), actor.id(), "只有商品所属卖家可以下架该商品");
        ListingStatus current = listing.status();
        if (current != ListingStatus.AVAILABLE && current != ListingStatus.PENDING_REVIEW) {
            throw new BusinessRuleException("只能撤回待审核商品或下架可售商品，当前状态："
                    + current.label() + "（已预订、已售商品不能下架）");
        }
        String fromState = current.label();
        applyRule(() -> listing.withdraw());
        work.saveListing(listing);
        recordListingEvent(work, actor.id(), AuditAction.WITHDRAW_LISTING, listing, fromState,
                listing.status().label(),
                current == ListingStatus.PENDING_REVIEW ? "卖家撤回待审核商品" : "卖家下架商品");
        commit(work);
        return ListingView.of(listing, actor.displayName());
    }

    /** 卖家重新提交审核：已下架 -> 待审核，内容版本不变（内容没改就不该产生新版本）。 */
    public ListingView resubmit(AuthenticatedSession session, String listingId) {
        WorkCopy work = store.beginWorkCopy();
        User actor = requireActiveActor(work, session, Capability.SELLER, "重新提交审核");
        Listing listing = requireListing(work, listingId);
        requireSameUser(listing.sellerId(), actor.id(), "只有商品所属卖家可以重新提交审核");
        if (listing.status() != ListingStatus.WITHDRAWN) {
            throw new BusinessRuleException("只有已下架商品可以重新提交审核，当前状态：" + listing.status().label());
        }
        String fromState = listing.status().label();
        applyRule(() -> listing.resubmitForReview());
        work.saveListing(listing);
        recordListingEvent(work, actor.id(), AuditAction.RESUBMIT_LISTING, listing, fromState,
                listing.status().label(), "卖家重新提交审核，内容版本 v" + listing.version());
        commit(work);
        return ListingView.of(listing, actor.displayName());
    }

    /** 管理员审核通过：待审核 -> 可售。 */
    public ListingView approve(AuthenticatedSession session, String listingId) {
        WorkCopy work = store.beginWorkCopy();
        User admin = requireAdmin(work, session, "审核商品");
        Listing listing = requireListing(work, listingId);
        if (listing.status() != ListingStatus.PENDING_REVIEW) {
            throw new BusinessRuleException("只有待审核商品可以审核通过，当前状态：" + listing.status().label());
        }
        String fromState = listing.status().label();
        applyRule(() -> listing.approve());
        work.saveListing(listing);
        recordListingEvent(work, admin.id(), AuditAction.APPROVE_LISTING, listing, fromState,
                listing.status().label(), "管理员审核通过，内容版本 v" + listing.version());
        commit(work);
        return ListingView.of(listing, displayNameOf(listing.sellerId()));
    }

    /** 管理员审核拒绝：待审核 -> 已下架，必须填写原因。 */
    public ListingView reject(AuthenticatedSession session, String listingId, String reason) {
        WorkCopy work = store.beginWorkCopy();
        User admin = requireAdmin(work, session, "审核拒绝商品");
        String normalizedReason = validateInput(() -> Texts.requireNonBlank(reason, "拒绝原因", Texts.REASON_MAX));
        Listing listing = requireListing(work, listingId);
        if (listing.status() != ListingStatus.PENDING_REVIEW) {
            throw new BusinessRuleException("只有待审核商品可以拒绝，当前状态：" + listing.status().label());
        }
        String fromState = listing.status().label();
        applyRule(() -> listing.withdraw());
        work.saveListing(listing);
        recordListingEvent(work, admin.id(), AuditAction.REJECT_LISTING, listing, fromState,
                listing.status().label(), normalizedReason);
        commit(work);
        return ListingView.of(listing, displayNameOf(listing.sellerId()));
    }

    /** 管理员平台下架：仅限可售商品，必须填写原因。 */
    public ListingView platformDelist(AuthenticatedSession session, String listingId, String reason) {
        WorkCopy work = store.beginWorkCopy();
        User admin = requireAdmin(work, session, "下架商品");
        String normalizedReason = validateInput(() -> Texts.requireNonBlank(reason, "下架原因", Texts.REASON_MAX));
        Listing listing = requireListing(work, listingId);
        if (listing.status() != ListingStatus.AVAILABLE) {
            throw new BusinessRuleException("平台直接下架只允许「可售」商品；待审核商品请走审核拒绝，"
                    + "已预订或已售商品不能直接下架。当前状态：" + listing.status().label());
        }
        String fromState = listing.status().label();
        applyRule(() -> listing.withdraw());
        work.saveListing(listing);
        recordListingEvent(work, admin.id(), AuditAction.WITHDRAW_LISTING, listing, fromState,
                listing.status().label(),
                "管理员平台下架（商品内容版本 v" + listing.version() + "）：" + normalizedReason);
        commit(work);
        return ListingView.of(listing, displayNameOf(listing.sellerId()));
    }

    private List<ListingView> toViews(List<Listing> listings) {
        List<ListingView> views = new ArrayList<>(listings.size());
        for (Listing listing : listings) {
            views.add(ListingView.of(listing, displayNameOf(listing.sellerId())));
        }
        return List.copyOf(views);
    }
}
