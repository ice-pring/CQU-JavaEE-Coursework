package campusloop.ui;

import campusloop.domain.ListingStatus;
import campusloop.domain.OrderStatus;
import campusloop.domain.ReviewVisibility;
import campusloop.service.AuthenticatedSession;
import campusloop.service.CampusLoopApp;
import campusloop.service.ServiceException;
import campusloop.service.dto.ListingView;
import campusloop.service.dto.MatchResult;
import campusloop.service.dto.OrderView;
import campusloop.service.dto.PlatformSummary;
import campusloop.service.dto.MessageView;
import java.util.List;

/** 展示层：只读视图与表格渲染，不执行交易动作。 */
final class ConsoleViews {
    private final CampusLoopApp app;
    private final ConsoleIO io;
    ConsoleViews(CampusLoopApp app, ConsoleIO io) { this.app = app; this.io = io; }

    void showMessagePage(List<MessageView> page, int offset) {
        for (int i = 0; i < page.size(); i++) {
            MessageView message = page.get(i);
            io.paragraph((offset + i + 1) + ") " + (message.read() ? "[已读] " : "[未读] ") + message.title());
            io.hint(io.muted("   " + message.orderId() + " · " + message.timeText()));
        }
    }

    /** 商品与订单采用同一列宽算法；其他对象保留调用者提供的专用展示。 */
    boolean showTablePage(List<?> page, int offset) {
        if (page.isEmpty()) { return false; }
        if (page.get(0) instanceof ListingView) {
            ConsoleTable table = itemTable("状态", 12);
            table.header();
            for (int i = 0; i < page.size(); i++) {
                if (i > 0) { table.separator(); }
                ListingView listing = (ListingView) page.get(i);
                table.row(Integer.toString(offset + i + 1), listing.id() + "  " + listing.title(),
                        listing.priceText(), listing.conditionLabel(), listing.status().label());
                table.note("交接 " + listing.pickupPoint() + " · 卖家 " + listing.sellerName()
                        + " · " + listing.defectDisclosure(), listing.hasDefect());
            }
            table.footer();
            return true;
        }
        if (page.get(0) instanceof OrderView) {
            ConsoleTable table = new ConsoleTable(io,
                    new ConsoleTable.Column("序号", 4, true),
                    new ConsoleTable.Column("订单 / 下单时商品", Math.max(12, io.contentWidth() - 34), false),
                    new ConsoleTable.Column("金额/元", 10, true),
                    new ConsoleTable.Column("交易状态", 12, false));
            table.header();
            for (int i = 0; i < page.size(); i++) {
                if (i > 0) { table.separator(); }
                OrderView order = (OrderView) page.get(i);
                table.row(Integer.toString(offset + i + 1), order.id() + "  " + order.snapshotTitle(),
                        order.snapshotPriceText(), order.status().label());
                table.note("买家 " + order.buyerName() + " · 卖家 " + order.sellerName()
                        + " · " + order.createdAtText(), false);
            }
            table.footer();
            return true;
        }
        return false;
    }

    void showMatchPage(List<MatchResult> page, int offset) {
        ConsoleTable table = itemTable("匹配分", 8);
        table.header();
        for (int i = 0; i < page.size(); i++) {
            if (i > 0) { table.separator(); }
            MatchResult result = page.get(i);
            ListingView listing = result.listing();
            table.row(Integer.toString(offset + i + 1), listing.id() + "  " + listing.title(),
                    listing.priceText(), listing.conditionLabel(), result.totalText());
            table.note("交接 " + listing.pickupPoint() + " · 卖家 " + listing.sellerName(), false);
            table.note("总分" + result.totalText() + " = " + result.breakdownText(), false);
            table.note(listing.defectDisclosure(), listing.hasDefect());
        }
        table.footer();
    }

    private ConsoleTable itemTable(String lastTitle, int lastWidth) {
        return new ConsoleTable(io,
                new ConsoleTable.Column("序号", 4, true),
                new ConsoleTable.Column("商品 / ID", Math.max(12, io.contentWidth() - 30 - lastWidth), false),
                new ConsoleTable.Column("价格/元", 10, true),
                new ConsoleTable.Column("成色", 6, false),
                new ConsoleTable.Column(lastTitle, lastWidth, false));
    }

    void platformSummary(PlatformSummary summary) {
        platformSummary(summary, "平台概览");
    }

    void platformSummary(PlatformSummary summary, String title) {
        io.heading(title);
        io.paragraph("商品 " + summary.listings() + " 件   订单 " + summary.orders()
                + " 笔   已成交 " + summary.completedOrders() + " 笔");
        io.paragraph("成交金额 " + summary.completedAmountText() + " 元 · 按完成订单的快照价格求和");
        io.blank();
        io.hint(io.muted("商品状态分布 · 每条按本次商品总数等比例显示"));
        distribution("待审核", summary.pendingReviewListings(), summary.listings(), false);
        distribution("可交易", summary.availableListings(), summary.listings(), true);
        distribution("已预订", summary.reservedListings(), summary.listings(), false);
        distribution("已售出", summary.soldListings(), summary.listings(), true);
        distribution("已下架", summary.withdrawnListings(), summary.listings(), false);
        io.blank();
        io.field("账号", summary.users() + " 个，其中冻结 " + summary.frozenUsers() + " 个");
        io.field("订单", "完成 " + summary.completedOrders() + " · 取消 " + summary.cancelledOrders());
        io.field("评价", "公开 " + summary.visibleReviews() + " / 全部 " + summary.reviews());
        io.field("业务记录", summary.events() + " 条（仅本次运行）");
    }

    private void distribution(String label, int count, int total, boolean positive) {
        int digits = Integer.toString(total).length();
        String suffix = String.format(java.util.Locale.ROOT, "  %" + digits + "d 件  %5.1f%%",
                count, total == 0 ? 0.0 : count * 100.0 / total);
        int cells = Math.max(2, Math.min(28, io.contentWidth() - 11 - TerminalText.width(suffix)));
        int filled = total == 0 ? 0 : (int) Math.round((double) count * cells / total);
        String bar = "━".repeat(filled);
        io.println("   " + label + "  " + (positive ? io.positive(bar) : io.accent(bar))
                + io.muted("·".repeat(cells - filled)) + suffix);
    }

    String renderListing(ListingView listing) {
        return TerminalText.clean(listing.id() + " " + listing.title() + "｜" + listing.priceText() + " 元｜成色 "
                + listing.conditionLabel() + "｜" + listing.pickupPoint() + "｜卖家 " + listing.sellerName())
                + "｜" + listingStatus(listing.status()) + (listing.hasDefect() ? "｜" + io.warning("有已知缺陷") : "");
    }

    String renderOrder(OrderView order) {
        return TerminalText.clean(order.id() + " " + order.snapshotTitle() + "｜" + order.snapshotPriceText() + " 元｜")
                + orderStatus(order.status()) + TerminalText.clean("｜买家 " + order.buyerName() + "｜卖家 " + order.sellerName());
    }

    void printListingDetail(ListingView listing) {
        io.heading("商品详情：" + listing.id());
        io.field("标题", listing.title());
        io.field("类别", listing.category());
        io.field("价格 / 成色", listing.priceText() + " 元 / " + listing.conditionLabel());
        io.field("缺陷声明", listing.defectDisclosure(), listing.hasDefect());
        io.field("交接地点", listing.pickupPoint());
        io.field("卖家", listing.sellerName() + "（" + listing.sellerId() + "）");
        io.field("卖家评分", app.reviewService().ratingSummary(listing.sellerId()).describe());
        io.hint("状态：" + listingStatus(listing.status()) + "｜内容版本：v" + listing.version());
    }

    void printOrderDetail(OrderView order, AuthenticatedSession session) {
        printOrderDetail(order, session, "订单详情：" + order.id());
    }

    void printOrderDetail(OrderView order, AuthenticatedSession session, String title) {
        io.heading(title);
        io.orderProgress(OrderProgress.reachedStage(order.status()));
        io.hint("状态：" + orderStatus(order.status()) + "｜创建时间：" + order.createdAtText());
        io.field("下一步", OrderProgress.nextStep(order, session.userId()));
        io.blank();
        io.field("买家", order.buyerName() + "（" + order.buyerId() + "）");
        io.field("卖家", order.sellerName() + "（" + order.sellerId() + "）");
        io.field("商品当前状态", order.listingId() + " / " + currentListingStatus(order.listingId()));
        io.field("下单时快照", order.snapshotTitle() + " / " + order.snapshotPriceText() + " 元 / " + order.snapshotConditionLabel());
        io.field("快照交接地点", order.snapshotPickupPoint());
        io.field("快照缺陷声明", order.snapshotDefectDisclosure());
        io.field("快照内容版本", "v" + order.listingVersion());
        if (order.status() == OrderStatus.COMPLETED) {
            app.reviewService().reviewOfOrder(session, order.id()).ifPresent(review -> {
                if (review.visibility() == ReviewVisibility.VISIBLE) {
                    io.field("本单评价", review.ratingStars() + " "
                            + (review.content().isEmpty() ? "（未填写文字）" : review.content()));
                } else {
                    io.field("本单评价", "已隐藏（不计入公开评分，原文由管理员保留）");
                }
            });
        }
        if (order.status() == OrderStatus.REQUESTED) {
            io.field("预约截止", order.expireAtText() + "（到点仍未接单会在下次进入菜单时自动释放）");
        }
        if (!"—".equals(order.cancelReasonText())) {
            io.field("取消原因", order.cancelReasonText()
                    + (order.cancelDetail().isEmpty() ? "" : "（" + order.cancelDetail() + "）"));
        }
    }

    String listingStatus(ListingStatus status) {
        return switch (status) {
            case AVAILABLE, SOLD -> io.positive(status.label());
            case PENDING_REVIEW, RESERVED -> io.warning(status.label());
            case WITHDRAWN -> io.muted(status.label());
        };
    }

    String orderStatus(OrderStatus status) {
        return switch (status) {
            case REQUESTED, WAITING_CONFIRMATION -> io.warning(status.label());
            case WAITING_HANDOVER -> io.accent(status.label());
            case COMPLETED -> io.positive(status.label());
            case CANCELLED -> io.muted(status.label());
        };
    }

    String currentListingStatus(String listingId) {
        try {
            ListingView listing = app.listingService().detail(listingId);
            return listing.statusLabel() + "（内容版本 v" + listing.version() + "）";
        } catch (ServiceException error) {
            return "无法读取（" + error.getMessage() + "）";
        }
    }
}
