package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.Listing;
import campusloop.domain.ListingStatus;
import campusloop.domain.MoneyRules;
import campusloop.domain.Order;
import campusloop.domain.OrderStatus;
import campusloop.domain.Review;
import campusloop.domain.TargetType;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.service.check.CheckGroup;
import campusloop.service.check.CheckRule;
import campusloop.service.dto.CheckItem;
import campusloop.service.dto.CheckReport;
import campusloop.service.dto.PlatformSummary;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 管理员一致性检查与平台统计。
 *
 * <p>检查项直接对应 PLAN 5.3 的不变量，每项输出「检查项、通过/失败、关联 ID、原因」。
 * <b>只报告，不修改历史</b>：发现问题时不会为了让检查通过而改写商品、订单或评价。
 *
 * <p>统计中的成交数量与金额由已完成订单及其快照计算，评价数量区分可见与全部，
 * 没有成交时金额为 0.00，不做任何估算。
 */
public final class ConsistencyService extends BaseService {

    ConsistencyService(DataStore store, Clock clock) {
        super(store, clock);
    }

    /** 执行一致性检查（管理员）。 */
    public CheckReport check(AuthenticatedSession session) {
        requireAdmin(session, "执行一致性检查");
        List<Listing> listings = store.listings().findAll();
        List<Order> orders = store.orders().findAll();
        List<Review> reviews = store.reviews().findAll();

        CheckGroup root = new CheckGroup("平台一致性",
                new CheckGroup("引用与交易状态",
                        new CheckRule("C01 外键", () -> checkForeignKeys(listings, orders, reviews)),
                        new CheckGroup("预订互斥与绑定",
                                new CheckRule("C02 唯一预订", () -> checkAtMostOneOpenOrderPerListing(orders)),
                                new CheckRule("C03 预订绑定", () -> checkReservedListingsBoundToOneOpenOrder(listings)),
                                new CheckRule("C04 无残留绑定", () -> checkNonReservedListingsHaveNoReservation(listings))),
                        new CheckGroup("成交与快照",
                                new CheckRule("C05 成交双向", () -> checkSoldListingsHaveExactlyOneCompletedOrder(listings, orders)),
                                new CheckRule("C06 快照", () -> checkOrderAndSnapshotConsistency(orders)),
                                new CheckRule("C07 终态释放", () -> checkTerminalOrdersDoNotOccupyListings(orders)),
                                new CheckRule("C08 开放订单", () -> checkOnlyReservedListingsHaveOpenOrders(listings, orders)))),
                new CheckGroup("评价资格",
                        new CheckRule("C09 评价约束", () -> checkReviewConstraints(reviews)),
                        new CheckRule("C10 唯一评价", () -> checkAtMostOneReviewPerOrder(reviews))),
                new CheckGroup("历史留痕",
                        new CheckRule("C11 成功事件", () -> checkSuccessChangesHaveEvents(orders)),
                        new CheckRule("C12 审计结构", () -> checkAuditStructure(listings, store.events()))));
        return new CheckReport(root.evaluate(), summary());
    }

    /** 平台统计。 */
    public PlatformSummary summary() {
        List<Listing> listings = store.listings().findAll();
        List<Order> orders = store.orders().findAll();
        List<Review> reviews = store.reviews().findAll();

        int completed = 0;
        int cancelled = 0;
        BigDecimal completedAmount = BigDecimal.ZERO;
        for (Order order : orders) {
            if (order.status() == OrderStatus.COMPLETED) {
                completed++;
                completedAmount = completedAmount.add(order.snapshot().price());
            } else if (order.status() == OrderStatus.CANCELLED) {
                cancelled++;
            }
        }
        return new PlatformSummary(
                store.users().count(),
                store.users().findAllBy(User::isFrozen).size(),
                listings.size(),
                countListings(listings, ListingStatus.PENDING_REVIEW),
                countListings(listings, ListingStatus.AVAILABLE),
                countListings(listings, ListingStatus.RESERVED),
                countListings(listings, ListingStatus.SOLD),
                countListings(listings, ListingStatus.WITHDRAWN),
                orders.size(),
                completed,
                cancelled,
                MoneyRules.format(completedAmount),
                reviews.size(),
                (int) reviews.stream().filter(Review::isVisible).count(),
                store.eventCount());
    }

    // ------------------------------------------------------------------
    // 检查项
    // ------------------------------------------------------------------

    private CheckItem checkForeignKeys(List<Listing> listings, List<Order> orders, List<Review> reviews) {
        String code = "C01";
        String description = "（不变量 7）商品、订单与评价引用的用户、商品、订单都存在";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Listing listing : listings) {
            if (store.users().findById(listing.sellerId()).isEmpty()) {
                related.add(listing.id());
                problems.add("商品 " + listing.id() + " 的卖家 " + listing.sellerId() + " 不存在");
            }
        }
        for (Order order : orders) {
            if (store.users().findById(order.buyerId()).isEmpty()) {
                related.add(order.id());
                problems.add("订单 " + order.id() + " 的买家 " + order.buyerId() + " 不存在");
            }
            if (store.users().findById(order.sellerId()).isEmpty()) {
                related.add(order.id());
                problems.add("订单 " + order.id() + " 的卖家 " + order.sellerId() + " 不存在");
            }
            if (store.listings().findById(order.listingId()).isEmpty()) {
                related.add(order.id());
                problems.add("订单 " + order.id() + " 的商品 " + order.listingId() + " 不存在");
            }
        }
        for (Review review : reviews) {
            if (store.orders().findById(review.orderId()).isEmpty()) {
                related.add(review.id());
                problems.add("评价 " + review.id() + " 的订单 " + review.orderId() + " 不存在");
            }
            if (store.users().findById(review.buyerId()).isEmpty()) {
                related.add(review.id());
                problems.add("评价 " + review.id() + " 的买家 " + review.buyerId() + " 不存在");
            }
            if (store.users().findById(review.sellerId()).isEmpty()) {
                related.add(review.id());
                problems.add("评价 " + review.id() + " 的卖家 " + review.sellerId() + " 不存在");
            }
        }
        return result(code, description, problems, problems.isEmpty()
                ? "订单 " + orders.size() + "／商品 " + listings.size() + "／评价 " + reviews.size()
                : joinText(related.stream().distinct().toList()));
    }

    private CheckItem checkAtMostOneOpenOrderPerListing(List<Order> orders) {
        String code = "C02";
        String description = "（不变量 1）每件商品最多有一个未终结订单";
        Map<String, List<Order>> openByListing = new HashMap<>();
        for (Order order : orders) {
            if (order.status().isOpen()) {
                openByListing.computeIfAbsent(order.listingId(), key -> new ArrayList<>()).add(order);
            }
        }
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Map.Entry<String, List<Order>> entry : openByListing.entrySet()) {
            related.add(entry.getKey());
            if (entry.getValue().size() > 1) {
                problems.add("商品 " + entry.getKey() + " 有 " + entry.getValue().size()
                        + " 个未终结订单：" + joinIds(entry.getValue()));
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkReservedListingsBoundToOneOpenOrder(List<Listing> listings) {
        String code = "C03";
        String description = "（不变量 1）已预订商品恰好绑定一个未终结订单且 ID 一致";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Listing listing : listings) {
            if (listing.status() != ListingStatus.RESERVED) {
                continue;
            }
            related.add(listing.id());
            Optional<String> reservedOrderId = listing.reservedOrderId();
            if (reservedOrderId.isEmpty()) {
                problems.add("商品 " + listing.id() + " 处于已预订但没有绑定订单");
                continue;
            }
            Optional<Order> order = store.orders().findById(reservedOrderId.get());
            if (order.isEmpty()) {
                problems.add("商品 " + listing.id() + " 绑定的订单 " + reservedOrderId.get() + " 不存在");
                continue;
            }
            if (!order.get().status().isOpen()) {
                problems.add("商品 " + listing.id() + " 绑定的订单 " + order.get().id()
                        + " 已是终态（" + order.get().status().label() + "）");
            }
            if (!order.get().listingId().equals(listing.id())) {
                problems.add("商品 " + listing.id() + " 绑定的订单 " + order.get().id()
                        + " 指向商品 " + order.get().listingId());
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkNonReservedListingsHaveNoReservation(List<Listing> listings) {
        String code = "C04";
        String description = "（不变量 1、4）非已预订商品不得保留预订绑定";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Listing listing : listings) {
            if (listing.status() == ListingStatus.RESERVED) {
                continue;
            }
            if (listing.reservedOrderId().isPresent()) {
                related.add(listing.id());
                problems.add("商品 " + listing.id() + " 状态为「" + listing.status().label()
                        + "」却仍绑定订单 " + listing.reservedOrderId().get());
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkSoldListingsHaveExactlyOneCompletedOrder(List<Listing> listings, List<Order> orders) {
        String code = "C05";
        String description = "（不变量 2）每件商品最多成交一次，已售商品与已完成订单一一对应";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        Map<String, List<Order>> completedByListing = new HashMap<>();
        for (Order order : orders) {
            if (order.status() == OrderStatus.COMPLETED) {
                completedByListing.computeIfAbsent(order.listingId(), key -> new ArrayList<>()).add(order);
            }
        }
        for (Listing listing : listings) {
            List<Order> completedOrders = completedByListing.getOrDefault(listing.id(), List.of());
            int completed = completedOrders.size();
            if (listing.status() != ListingStatus.SOLD && completed == 0) {
                continue;
            }
            related.add(listing.id());
            if (completed > 1) {
                problems.add("商品 " + listing.id() + " 有 " + completed + " 个已完成订单：" + joinIds(completedOrders));
            }
            if (listing.status() == ListingStatus.SOLD && completed != 1) {
                problems.add("商品 " + listing.id() + " 处于已售，但对应的已完成订单数量为 " + completed);
            } else if (listing.status() != ListingStatus.SOLD && completed > 0) {
                problems.add("商品 " + listing.id() + " 已有已完成订单，却处于「" + listing.status().label() + "」");
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkOrderAndSnapshotConsistency(List<Order> orders) {
        String code = "C06";
        String description = "（不变量 3）订单与快照、商品所属人一致，买家不同于卖家";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Order order : orders) {
            related.add(order.id());
            if (order.buyerId().equals(order.sellerId())) {
                problems.add("订单 " + order.id() + " 的买家与卖家相同");
            }
            if (!order.snapshot().buyerId().equals(order.buyerId())
                    || !order.snapshot().sellerId().equals(order.sellerId())
                    || !order.snapshot().listingId().equals(order.listingId())) {
                problems.add("订单 " + order.id() + " 与快照中的 ID 不一致");
            }
            Optional<Listing> listing = store.listings().findById(order.listingId());
            if (listing.isPresent() && !listing.get().sellerId().equals(order.sellerId())) {
                problems.add("订单 " + order.id() + " 的卖家 " + order.sellerId()
                        + " 与商品所属人 " + listing.get().sellerId() + " 不一致");
            }
            if (listing.isPresent() && order.snapshot().listingVersion() > listing.get().version()) {
                problems.add("订单 " + order.id() + " 的快照版本 " + order.snapshot().listingVersion()
                        + " 超过商品 " + listing.get().id() + " 的当前版本 " + listing.get().version());
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkTerminalOrdersDoNotOccupyListings(List<Order> orders) {
        String code = "C07";
        String description = "（不变量 4）终态订单不再占用商品";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Order order : orders) {
            if (order.status().isOpen()) {
                continue;
            }
            Optional<Listing> listing = store.listings().findById(order.listingId());
            if (listing.isEmpty() || listing.get().reservedOrderId().isEmpty()) {
                continue;
            }
            if (listing.get().reservedOrderId().get().equals(order.id())) {
                related.add(order.id());
                problems.add("订单 " + order.id() + " 已是「" + order.status().label()
                        + "」，但商品 " + listing.get().id() + " 仍绑定该订单");
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkOnlyReservedListingsHaveOpenOrders(List<Listing> listings, List<Order> orders) {
        String code = "C08";
        String description = "（不变量 8）只有已预订商品可以存在未终结订单";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Listing listing : listings) {
            if (listing.status() == ListingStatus.RESERVED) {
                continue;
            }
            for (Order order : orders) {
                if (order.listingId().equals(listing.id()) && order.status().isOpen()) {
                    related.add(listing.id());
                    problems.add("商品 " + listing.id() + " 状态为「" + listing.status().label()
                            + "」却存在未终结订单 " + order.id());
                }
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkReviewConstraints(List<Review> reviews) {
        String code = "C09";
        String description = "（不变量 6）评价对应已完成订单及其真实买家，评分在 1 至 5";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Review review : reviews) {
            related.add(review.id());
            Optional<Order> order = store.orders().findById(review.orderId());
            if (order.isEmpty()) {
                continue;
            }
            if (order.get().status() != OrderStatus.COMPLETED) {
                problems.add("评价 " + review.id() + " 对应的订单 " + order.get().id()
                        + " 状态为「" + order.get().status().label() + "」");
            }
            if (!review.buyerId().equals(order.get().buyerId())) {
                problems.add("评价 " + review.id() + " 的买家与订单买家不一致");
            }
            if (!review.sellerId().equals(order.get().sellerId())) {
                problems.add("评价 " + review.id() + " 的卖家与订单卖家不一致");
            }
            if (review.rating() < 1 || review.rating() > 5) {
                problems.add("评价 " + review.id() + " 的评分 " + review.rating() + " 越界");
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkAtMostOneReviewPerOrder(List<Review> reviews) {
        String code = "C10";
        String description = "（不变量 6）每个订单最多一条评价";
        Map<String, Integer> counts = new HashMap<>();
        for (Review review : reviews) {
            counts.merge(review.orderId(), 1, Integer::sum);
        }
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > 1) {
                related.add(entry.getKey());
                problems.add("订单 " + entry.getKey() + " 有 " + entry.getValue() + " 条评价");
            }
        }
        return result(code, description, problems, joinText(related));
    }

    private CheckItem checkSuccessChangesHaveEvents(List<Order> orders) {
        String code = "C11";
        String description = "（不变量 9）每个已完成或已取消的订单都有对应的成功事件";
        List<AuditEvent> events = store.events();
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Order order : orders) {
            boolean found;
            if (order.status() == OrderStatus.COMPLETED) {
                found = events.stream().anyMatch(event -> event.action() == AuditAction.CONFIRM_RECEIPT
                        && order.id().equals(event.targetId()));
                if (!found) {
                    problems.add("已完成订单 " + order.id() + " 缺少买家确认事件");
                }
            } else if (order.status() == OrderStatus.CANCELLED) {
                found = events.stream().anyMatch(event -> (event.action() == AuditAction.CANCEL_ORDER
                        || event.action() == AuditAction.REJECT_ORDER
                        || event.action() == AuditAction.EXPIRED_ORDER) && order.id().equals(event.targetId()));
                if (!found) {
                    problems.add("已取消订单 " + order.id() + " 缺少取消、拒绝或超时释放事件");
                }
            } else {
                continue;
            }
            if (!found) {
                related.add(order.id());
            }
        }
        return result(code, description, problems, joinText(related));
    }

    /** 只检查当前记录的结构与引用，不据此声称能够重放或验证全部历史变更。 */
    private CheckItem checkAuditStructure(List<Listing> listings, List<AuditEvent> events) {
        String code = "C12";
        String description = "（不变量 7）商品内容版本、审计序号与事件引用正确";
        List<String> problems = new ArrayList<>();
        List<String> related = new ArrayList<>();
        for (Listing listing : listings) {
            if (listing.version() < 1) {
                related.add(listing.id());
                problems.add("商品 " + listing.id() + " 的内容版本必须为正数");
            }
        }
        long expectedSequence = 1;
        for (AuditEvent event : events) {
            List<String> eventProblems = new ArrayList<>();
            if (event.sequence() != expectedSequence) {
                eventProblems.add("序号应为 " + expectedSequence + "，实际为 " + event.sequence());
            }
            expectedSequence++;
            if (!AuditEvent.SYSTEM_ACTOR.equals(event.actorId())
                    && store.users().findById(event.actorId()).isEmpty()) {
                eventProblems.add("操作者 " + event.actorId() + " 不存在");
            }
            boolean targetExists = switch (event.targetType()) {
                case USER -> store.users().findById(event.targetId()).isPresent();
                case LISTING -> store.listings().findById(event.targetId()).isPresent();
                case ORDER -> store.orders().findById(event.targetId()).isPresent();
                case REVIEW -> store.reviews().findById(event.targetId()).isPresent();
            };
            if (!targetExists) {
                eventProblems.add("目标" + event.targetType().label() + " " + event.targetId() + " 不存在");
            }
            if (event.orderId() != null && store.orders().findById(event.orderId()).isEmpty()) {
                eventProblems.add("关联订单 " + event.orderId() + " 不存在");
            }
            if (event.listingId() != null) {
                Optional<Listing> listing = store.listings().findById(event.listingId());
                if (listing.isEmpty()) {
                    eventProblems.add("关联商品 " + event.listingId() + " 不存在");
                } else if (event.listingVersion() < 1 || event.listingVersion() > listing.get().version()) {
                    eventProblems.add("商品 " + event.listingId() + " 的事件版本 " + event.listingVersion()
                            + " 不在有效范围 1 至 " + listing.get().version());
                }
            } else if (event.listingVersion() != 0) {
                eventProblems.add("没有关联商品却记录了商品版本 " + event.listingVersion());
            }
            if (event.targetType() == TargetType.ORDER
                    && !event.targetId().equals(event.orderId())) {
                eventProblems.add("订单目标与关联订单 ID 不一致");
            }
            if (event.targetType() == TargetType.LISTING
                    && !event.targetId().equals(event.listingId())) {
                eventProblems.add("商品目标与关联商品 ID 不一致");
            }
            if (!eventProblems.isEmpty()) {
                String id = "事件#" + event.sequence();
                related.add(id);
                problems.add(id + "：" + String.join("，", eventProblems));
            }
        }
        return result(code, description, problems, joinText(related));
    }

    // ------------------------------------------------------------------

    private static CheckItem result(String code, String description, List<String> problems, String relatedIds) {
        if (problems.isEmpty()) {
            return CheckItem.pass(code, description, relatedIds);
        }
        return CheckItem.fail(code, description, relatedIds, String.join("；", problems));
    }

    private static int countListings(List<Listing> listings, ListingStatus status) {
        return (int) listings.stream().filter(listing -> listing.status() == status).count();
    }

    private static String joinIds(List<Order> orders) {
        return String.join("、", orders.stream().map(Order::id).toList());
    }

    private static String joinText(List<String> values) {
        return values.isEmpty() ? "—" : String.join("、", values);
    }
}
