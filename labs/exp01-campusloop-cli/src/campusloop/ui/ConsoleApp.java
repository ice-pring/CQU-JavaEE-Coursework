package campusloop.ui;

import campusloop.annotation.MenuAction;
import campusloop.annotation.MenuGroup;
import campusloop.demo.DemoData;
import campusloop.domain.AuditEvent;
import campusloop.domain.ConditionGrade;
import campusloop.domain.ListingStatus;
import campusloop.domain.MemberKind;
import campusloop.domain.OrderStatus;
import campusloop.domain.ReviewVisibility;
import campusloop.domain.Texts;
import campusloop.policy.RankingPolicy;
import campusloop.policy.ScoreComponent;
import campusloop.service.AuthenticatedSession;
import campusloop.service.CampusLoopApp;
import campusloop.service.ServiceException;
import campusloop.service.dto.CheckItem;
import campusloop.service.dto.CheckReport;
import campusloop.service.dto.ExportResult;
import campusloop.service.dto.ListingView;
import campusloop.service.dto.MatchQuery;
import campusloop.service.dto.MatchResult;
import campusloop.service.dto.MessageView;
import campusloop.service.dto.OrderView;
import campusloop.service.dto.RatingSummary;
import campusloop.service.dto.ReviewView;
import campusloop.service.dto.TimeText;
import campusloop.service.dto.UserProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.function.Function;

/**
 * 命令行界面：菜单、输入收集、结果展示与会话状态。
 *
 * <p>职责边界：本类只收集输入、调用服务、展示结果。
 * 所有权限与状态判断都在服务层完成，界面不做「因为隐藏了菜单所以不允许」这种假设。
 */
public final class ConsoleApp {

    private static final int PAGE_SIZE = 8;

    private final CampusLoopApp app;
    private final ConsoleIO io;
    private final boolean demoMode;
    private final ConsoleViews views;
    private final ConsoleForms forms;
    private AuthenticatedSession session;

    public ConsoleApp(CampusLoopApp app, ConsoleIO io, boolean demoMode) {
        this.app = app;
        this.io = io;
        this.demoMode = demoMode;
        this.views = new ConsoleViews(app, io);
        this.forms = new ConsoleForms(io);
    }

    /** 主循环：未登录 -> 登录后（校园用户 / 管理员），直到退出。 */
    public void run() {
        run(false);
    }

    public void run(boolean guidedTour) {
        printBanner();
        if (guidedTour && demoMode) { session = DemoTour.show(app, io, views); }
        while (!io.isInputClosed()) {
            if (session == null) {
                if (!showMenu(MenuGroup.GUEST)) {
                    break;
                }
            } else if (session.isAdministrator()) {
                if (!showMenu(MenuGroup.ADMIN)) {
                    session = null;
                }
            } else if (!showMenu(MenuGroup.MEMBER)) {
                session = null;
            }
        }
        io.blank();
        io.println("已退出 CampusLoop。运行期间的数据保存在内存中，进程结束后重置。");
    }

    /**
     * 显示某个分组的菜单并分发动作。
     *
     * <p>菜单项由 {@link ConsoleMenu} 真实读取 {@code @MenuAction} 元数据得到，界面不硬编码编号。
     *
     * @return {@code false} 表示离开当前菜单（游客菜单即退出程序，登录后菜单即退出登录）
     */
    private boolean showMenu(MenuGroup group) {
        cleanupExpiredOrders();
        List<ConsoleMenu.MenuEntry> entries = ConsoleMenu.entries(this, group);
        io.heading(menuHeading(group));
        if (session != null && !session.isAdministrator()) {
            long unread = app.messageService().unreadCount(session);
            io.hint(io.muted("站内消息：") + (unread == 0 ? io.muted("暂无未读") : io.accent(unread + " 条未读")));
            if (app.userService().myProfile(session).frozen()) {
                io.hint(io.warning("账号已冻结：可浏览和处理已有订单，不能发布商品或新增下单。"));
            }
            io.blank();
        }
        for (int index = 0; index < entries.size(); index++) {
            io.menuItem(index + 1, entries.get(index).title());
        }
        io.blank();
        io.menuItem(0, group == MenuGroup.GUEST ? "退出程序" : "退出登录");
        io.blank();

        Optional<Integer> choice = io.readChoice("请选择：", entries.size());
        if (choice.isEmpty()) {
            return !io.isInputClosed();
        }
        if (choice.get() == 0) {
            return false;
        }
        // 用户可能在输入处停留到预约截止，执行所选命令前再处理到期预约。
        cleanupExpiredOrders();
        return new MenuInvoker(io).invoke(entries.get(choice.get() - 1));
    }

    /**
     * 在每个命令入口清理超时订单。
     *
     * <p>清理**不是实时**的，也没有后台线程或睡眠：只有下一次进入命令入口时才会执行，
     * 这一点在界面提示与报告中都必须如实说明。
     */
    private void cleanupExpiredOrders() {
        List<String> expiredOrderIds;
        try {
            expiredOrderIds = app.orderService().expireOverdueOrders();
        } catch (RuntimeException error) {
            io.failure("清理超时订单失败：" + error.getMessage());
            return;
        }
        if (!expiredOrderIds.isEmpty()) {
            io.info("已自动释放 " + expiredOrderIds.size() + " 笔超时未接单的预约："
                    + String.join("、", expiredOrderIds) + "（商品已按卖家账号状态释放）");
        }
    }

    private String menuHeading(MenuGroup group) {
        return switch (group) {
            case GUEST -> "未登录";
            case MEMBER -> session.displayName() + " / " + session.roleLabel();
            case ADMIN -> "管理员控制台：" + session.displayName();
        };
    }

    private void printBanner() {
        StartupScreen.show(io, demoMode);
    }

    // ------------------------------------------------------------------
    // 菜单
    // ------------------------------------------------------------------

    // 菜单动作：由 @MenuAction 声明标题与顺序，界面按元数据渲染，不硬编码编号。

    @MenuAction(group = MenuGroup.GUEST, order = 1, title = "注册新账号（只能创建校园用户）")
    void guestRegister() {
        doRegister();
    }

    @MenuAction(group = MenuGroup.GUEST, order = 2, title = "登录")
    void guestLogin() {
        doLogin();
    }

    @MenuAction(group = MenuGroup.GUEST, order = 3, title = "匹配浏览商品（游客只能浏览）")
    void guestBrowse() {
        doBrowse(false);
    }

    @MenuAction(group = MenuGroup.GUEST, order = 4, title = "以演示账号快捷登录")
    void guestDemoLogin() {
        doDemoLogin();
    }

    @MenuAction(group = MenuGroup.GUEST, order = 5, title = "快速浏览（使用默认匹配条件）")
    void guestQuickBrowse() {
        browseResults(false, MatchQuery.none(), RankingPolicy.byId("CONDITION_FIRST"));
    }

    @MenuAction(group = MenuGroup.MEMBER, order = 1, title = "匹配并下单（可切换排序策略）")
    void memberMatch() {
        doBrowse(true);
    }

    @MenuAction(group = MenuGroup.MEMBER, order = 2, title = "我的订单（处理 / 评价 / 时间线）")
    void memberOrders() {
        doMyOrders();
    }

    @MenuAction(group = MenuGroup.MEMBER, order = 3, title = "我发布的商品（发布 / 编辑 / 下架 / 重新提交）")
    void memberListings() {
        doMyListings();
    }

    @MenuAction(group = MenuGroup.MEMBER, order = 4, title = "我的资料与卖家评分")
    void memberProfile() {
        doMyProfile();
    }

    @MenuAction(group = MenuGroup.MEMBER, order = 5, title = "导出我的订单 CSV")
    void memberExportOrders() {
        doExportOrders();
    }

    @MenuAction(group = MenuGroup.MEMBER, order = 6, title = "站内消息（交易进展 / 未读提醒）")
    void memberMessages() {
        doMessages();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 1, title = "审核商品（通过 / 拒绝）")
    void adminReviewQueue() {
        doReviewQueue();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 2, title = "全部商品（平台下架）")
    void adminAllListings() {
        doAllListings();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 3, title = "用户管理（冻结 / 解冻）")
    void adminUsers() {
        doUserAdmin();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 4, title = "全部订单（查看时间线）")
    void adminOrders() {
        doAllOrders();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 5, title = "评价管理（隐藏违规评价）")
    void adminReviews() {
        doReviewAdmin();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 6, title = "匹配浏览商品")
    void adminBrowse() {
        doBrowse(false);
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 7, title = "一致性检查与平台统计")
    void adminConsistency() {
        doConsistencyCheck();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 8, title = "导出订单 CSV（全部）")
    void adminExportOrders() {
        doExportOrders();
    }

    @MenuAction(group = MenuGroup.ADMIN, order = 9, title = "平台概览（交易汇总 / 状态分布）")
    void adminDashboard() {
        CheckReport report = app.consistencyService().check(session);
        views.platformSummary(report.summary());
    }

    // ------------------------------------------------------------------
    // 未登录
    // ------------------------------------------------------------------

    private void doRegister() {
        io.heading("注册新账号");
        io.println("普通注册只能创建校园用户（同时具备买家与卖家能力），不能创建管理员。");
        Optional<String> username = io.readLine("登录名（直接回车取消）：");
        if (username.isEmpty()) {
            return;
        }
        Optional<String> displayName = io.readLine("显示名：");
        if (displayName.isEmpty()) {
            return;
        }
        Optional<String> password = io.readPassword("密码（至少 6 位）：");
        if (password.isEmpty()) {
            return;
        }
        MemberKind kind = pickMemberKind();
        if (kind == null) {
            return;
        }
        try {
            UserProfile profile = app.userService().register(username.get(), password.get(), displayName.get(), kind);
            io.success("注册完成：" + profile.displayName() + "（" + profile.id() + "，"
                    + profile.memberKindLabel() + "，" + profile.roleLabel() + "）");
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void doLogin() {
        io.heading("登录");
        Optional<String> username = io.readLine("登录名（直接回车取消）：");
        if (username.isEmpty()) {
            return;
        }
        Optional<String> password = io.readPassword("密码：");
        if (password.isEmpty()) {
            return;
        }
        try {
            session = app.userService().login(username.get(), password.get());
            io.success(session.displayName() + " 已登录（" + session.roleLabel() + "）");
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void doDemoLogin() {
        if (!demoMode) {
            io.info("演示账号快捷登录只在 --demo 演示模式下可用；普通模式请使用注册与登录。");
            return;
        }
        io.heading("演示账号快捷登录");
        List<UserProfile> accounts = DemoData.QUICK_LOGIN_IDS.stream()
                .map(id -> app.userService().profileOf(id)).flatMap(Optional::stream).toList();
        ConsoleTable table = new ConsoleTable(io, new ConsoleTable.Column("序号", 4, true),
                new ConsoleTable.Column("账号ID", 7, false), new ConsoleTable.Column("显示名", 14, false),
                new ConsoleTable.Column("身份", Math.max(12, io.contentWidth() - 35), false));
        table.header();
        for (int i = 0; i < accounts.size(); i++) {
            UserProfile profile = accounts.get(i);
            table.row(Integer.toString(i + 1), profile.id(), profile.displayName(),
                    profile.memberKindLabel() + " / " + profile.roleLabel());
        }
        table.footer();
        String value = forms.optionalText("输入序号或账号 ID（0或回车返回）：", "账号ID", Texts.ID_MAX);
        if (value == null || value.isEmpty() || value.equals("0")) { return; }
        String userId = value.toUpperCase(Locale.ROOT);
        if (value.matches("[0-9]+")) {
            try {
                int index = Integer.parseInt(value);
                if (index < 1 || index > accounts.size()) { throw new NumberFormatException(); }
                userId = accounts.get(index - 1).id();
            } catch (NumberFormatException error) {
                io.info("请输入列表中的序号，或直接输入账号 ID，例如 U001。");
                return;
            }
        }
        session = app.userService().demoLoginAs(userId);
        io.success(session.displayName() + " 已登录（演示模式，未校验口令）");
    }

    // ------------------------------------------------------------------
    // 浏览与下单
    // ------------------------------------------------------------------

    private void doBrowse(boolean allowOrder) {
        io.heading("可解释匹配");
        io.println("先按条件过滤，再按策略打分排序；结果显示总分与分项贡献。");
        MatchQuery query = collectMatchQuery();
        if (query == null) {
            return;
        }
        RankingPolicy policy = pickPolicy();
        if (policy == null) {
            return;
        }
        browseResults(allowOrder, query, policy);
    }

    private void browseResults(boolean allowOrder, MatchQuery query, RankingPolicy policy) {
        io.heading("校园商品");
        while (!io.isInputClosed()) {
            List<MatchResult> results;
            try { results = app.matchService().match(session, query, policy); }
            catch (ServiceException error) { io.failure(error.getMessage()); return; }
            io.blank();
            StringBuilder header = new StringBuilder("策略：").append(policy.label());
            if (!results.isEmpty()) {
                int effectiveWeight = results.get(0).effectiveWeightSum();
                int fullWeight = policy.weight(ScoreComponent.PRICE) + policy.weight(ScoreComponent.CONDITION)
                        + policy.weight(ScoreComponent.LOCATION);
                if (effectiveWeight < fullWeight) {
                    header.append("（有效权重 ").append(effectiveWeight).append("/").append(fullWeight)
                            .append("，未输入的分项不参与）");
                }
            }
            header.append("｜符合条件的商品 ").append(results.size()).append(" 件（按总分降序）");
            io.paragraph(header.toString());
            if (results.isEmpty()) { io.info("没有符合条件的商品；可选择“修改筛选条件”放宽预算、类别等条件。"); }
            int switchOption = results.size() + 1;
            int compareOption = results.size() + 2;
            int editOption = results.size() + 3;
            Optional<Integer> choice = new PagedSelector(io, PAGE_SIZE).select(results.size(), editOption,
                    aliasesFor(results), (start, end) -> views.showMatchPage(results.subList(start, end), start), () -> {
                        io.menuItem(switchOption, "切换排序策略重看");
                        io.menuItem(compareOption, "对比三种策略的前 3 名");
                        io.menuItem(editOption, "修改筛选条件");
                        io.menuItem(0, "返回");
                    }, "输入商品序号、商品 ID 或操作编号");
            if (choice.isEmpty()) { return; }
            if (choice.get() == switchOption) {
                RankingPolicy next = pickPolicy(policy);
                if (io.isInputClosed()) { return; }
                if (next != null) { policy = next; }
                continue;
            }
            if (choice.get() == compareOption) { printPolicyComparison(query); continue; }
            if (choice.get() == editOption) {
                MatchQuery next = collectMatchQuery();
                if (io.isInputClosed()) { return; }
                if (next != null) { query = next; }
                continue;
            }
            MatchResult chosen = results.get(choice.get() - 1);
            views.printListingDetail(chosen.listing());
            if (allowOrder) { offerOrder(chosen.listing()); }
            else { io.info("游客可以浏览；下单请在登录后进行。"); }
        }
    }

    /** 收集过滤条件；返回 null 表示用户取消了本次输入。 */
    private MatchQuery collectMatchQuery() {
        io.paragraph("回车使用默认条件；输入 /back 可取消本次表单。类别、预算、关键字和地点留空表示不限。");
        String category = forms.optionalText("  类别：", "类别", Texts.CATEGORY_MAX);
        if (category == null) { return null; }
        String budget = forms.money("  预算上限：", true);
        if (budget == null) { return null; }
        String keyword = forms.optionalText("  关键字（匹配标题/类别/交接地点）：", "关键字", Texts.TITLE_MAX);
        if (keyword == null) { return null; }
        Selection<ConditionGrade> minimum = pickOptionalCondition();
        if (minimum.aborted()) { return null; }
        Boolean excludeDefects = forms.yesNo("  排除已知缺陷商品？(y/N，回车默认 n)：", false);
        if (excludeDefects == null) { return null; }
        String point = forms.optionalText("  偏好交接地点（不代表距离）：", "地点", Texts.PICKUP_MAX);
        if (point == null) { return null; }
        return MatchQuery.builder().category(category).budget(budget).keyword(keyword)
                .minimumCondition(minimum.value()).excludeKnownDefects(excludeDefects)
                .preferredPickupPoint(point).build();
    }

    /** 最低成色：1 不限，2 近新，3 良好，4 可用。 */
    private Selection<ConditionGrade> pickOptionalCondition() {
        io.println("  最低成色：1. 不限   2. 近新   3. 良好   4. 可用   0. 返回");
        Integer choice = forms.choice("  选择最低成色（回车不限）：", 4, 1);
        if (choice == null || choice == 0) { return Selection.abort(); }
        return switch (choice) {
            case 2 -> Selection.ok(ConditionGrade.LIKE_NEW);
            case 3 -> Selection.ok(ConditionGrade.GOOD);
            case 4 -> Selection.ok(ConditionGrade.USABLE);
            default -> Selection.ok(null);
        };
    }

    private RankingPolicy pickPolicy() { return pickPolicy(null); }

    private RankingPolicy pickPolicy(RankingPolicy current) {
        List<RankingPolicy> policies = RankingPolicy.all();
        int defaultIndex = current == null ? 1 : policies.indexOf(current) + 1;
        if (defaultIndex < 1) { defaultIndex = 1; }
        io.println("  排序策略：");
        for (int index = 0; index < policies.size(); index++) {
            RankingPolicy policy = policies.get(index);
            io.println("    " + (index + 1) + ". " + policy.label() + "（价格 " + policy.weight(ScoreComponent.PRICE)
                    + " / 成色 " + policy.weight(ScoreComponent.CONDITION)
                    + " / 地点 " + policy.weight(ScoreComponent.LOCATION) + "）");
        }
        Integer choice = forms.choice("  选择策略（回车采用" + policies.get(defaultIndex - 1).label() + "，0返回）：",
                policies.size(), defaultIndex);
        return choice == null || choice == 0 ? null : policies.get(choice - 1);
    }

    /** 同一查询条件下三种策略的结果对比，用于展示「换策略会改变排序」。 */
    private void printPolicyComparison(MatchQuery query) {
        io.println("同一查询条件下三种策略的结果对比（各取前 3 名）：");
        for (RankingPolicy candidate : RankingPolicy.all()) {
            io.println("  " + io.accent(candidate.label()));
            List<MatchResult> results;
            try {
                results = app.matchService().match(session, query, candidate);
            } catch (ServiceException error) {
                io.failure(error.getMessage());
                return;
            }
            if (results.isEmpty()) {
                io.hint("（无结果）");
                continue;
            }
            int limit = Math.min(3, results.size());
            for (int index = 0; index < limit; index++) {
                io.paragraph(results.get(index).scoreLine());
            }
        }
    }

    private void offerOrder(ListingView listing) {
        if (listing.status() != ListingStatus.AVAILABLE) {
            io.info("该商品当前状态为「" + listing.statusLabel() + "」，不能下单。");
            return;
        }
        if (listing.sellerId().equals(session.userId())) {
            io.info("这是你自己发布的商品，不能购买。");
            return;
        }
        io.blank();
        io.println(io.strong("  下单摘要（请确认后提交）"));
        io.field("商品", listing.id() + " " + listing.title());
        io.field("卖家", listing.sellerName());
        io.field("价格", listing.priceText() + " 元");
        io.field("成色 / 交接", listing.conditionLabel() + " / " + listing.pickupPoint());
        io.field("缺陷声明", listing.defectDisclosure(), listing.hasDefect());
        io.field("内容版本", "v" + listing.version());
        Optional<Boolean> confirmed = io.readYesNo("确认下单吗？(y/n)：");
        if (confirmed.isEmpty() || !confirmed.get()) {
            io.println("已取消下单。");
            return;
        }
        try {
            OrderView order = app.orderService().createOrder(session, listing.id(), true);
            io.success("订单 " + order.id() + " 已创建，状态：" + order.statusLabel() + "。");
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 我的订单
    // ------------------------------------------------------------------

    private void doMyOrders() {
        io.heading("我的订单");
        List<OrderView> orders;
        try {
            orders = app.orderService().myOrders(session);
        } catch (ServiceException error) {
            io.failure(error.getMessage());
            return;
        }
        if (orders.isEmpty()) {
            io.println("你还没有参与任何订单。");
            return;
        }
        OrderView chosen = chooseFrom(orders, views::renderOrder, "输入编号处理订单").orElse(null);
        if (chosen == null) {
            return;
        }
        handleOrder(chosen.id());
    }

    private void handleOrder(String orderId) {
        while (!io.isInputClosed()) {
            cleanupExpiredOrders();
            OrderView order;
            try {
                order = app.orderService().detail(session, orderId);
            } catch (ServiceException error) {
                io.failure(error.getMessage());
                return;
            }
            views.printOrderDetail(order, session);

            boolean isBuyer = order.buyerId().equals(session.userId());
            boolean isSeller = order.sellerId().equals(session.userId());
            List<String> options = new ArrayList<>();
            if (isSeller && order.status() == OrderStatus.REQUESTED) {
                options.add("接单");
                options.add("拒绝接单");
            }
            if (isSeller && order.status() == OrderStatus.WAITING_HANDOVER) {
                options.add("标记已交付");
            }
            if (isBuyer && order.status() == OrderStatus.WAITING_CONFIRMATION) {
                options.add("确认完成");
            }
            if ((isBuyer || isSeller) && order.status().canTransitionTo(OrderStatus.CANCELLED)) {
                options.add("取消订单");
            }
            if (isBuyer && order.status() == OrderStatus.COMPLETED
                    && app.reviewService().reviewOfOrder(session, orderId).isEmpty()) {
                options.add("评价本次交易");
            }
            options.add("查看该商品当前状态");
            options.add("查看订单时间线");

            io.println(io.strong("  可用操作"));
            for (int index = 0; index < options.size(); index++) {
                io.menuItem(index + 1, options.get(index));
            }
            io.menuItem(0, "返回");
            Optional<Integer> choice = io.readChoice("请选择：", options.size());
            if (choice.isEmpty() || choice.get() == 0) {
                return;
            }
            cleanupExpiredOrders();
            String action = options.get(choice.get() - 1);
            try {
                switch (action) {
                    case "接单" -> {
                        app.orderService().accept(session, orderId);
                        io.success("已接单，订单进入等待交付。");
                    }
                    case "拒绝接单" -> {
                        app.orderService().reject(session, orderId, "卖家暂不出售");
                        io.success("已拒绝接单，订单取消。");
                    }
                    case "标记已交付" -> {
                        Boolean confirmed = forms.yesNo("确认已在线下将商品交给买家？(y/N，回车不提交)：", false);
                        if (!Boolean.TRUE.equals(confirmed)) { io.info("未标记交付，订单状态保持不变。"); break; }
                        app.orderService().markHandover(session, orderId);
                        io.success("已标记交付，等待买家确认。");
                    }
                    case "确认完成" -> {
                        io.paragraph("请先核对实物与下单快照。确认后交易完成，不能再取消本单。");
                        Boolean confirmed = forms.yesNo("确认验收完成？(y/N，回车不提交)：", false);
                        if (!Boolean.TRUE.equals(confirmed)) { io.info("未确认完成，订单状态保持不变。"); break; }
                        app.orderService().confirm(session, orderId);
                        io.success("已确认完成，商品转为已售。");
                    }
                    case "取消订单" -> {
                        String detail = forms.optionalText("取消说明（可直接回车，/back放弃取消）：", "取消说明", Texts.REASON_MAX);
                        if (detail == null) {
                            return;
                        }
                        app.orderService().cancel(session, orderId, detail);
                        io.success("订单已取消。");
                    }
                    case "评价本次交易" -> submitReview(order);
                    case "查看订单时间线" -> printTimeline(order);
                    default -> views.printListingDetail(app.listingService().detail(order.listingId()));
                }
            } catch (ServiceException error) {
                io.failure(error.getMessage());
            }
        }
    }

    private void submitReview(OrderView order) {
        Optional<Integer> rating = io.readRating("评分 1-5（直接回车取消）：");
        if (rating.isEmpty()) {
            return;
        }
        String content = io.readRaw("评价内容（可直接回车留空）：");
        if (content == null) {
            return;
        }
        try {
            ReviewView review = app.reviewService().submit(session, order.id(), rating.get(), content);
            io.success("评价已提交：" + review.ratingStars());
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void printTimeline(OrderView order) {
        List<AuditEvent> events = app.auditService().eventsForOrder(session, order.id());
        io.println("订单 " + order.id() + " 的业务时间线（本次运行内的记录，按事件序号排列）：");
        if (events.isEmpty()) {
            io.hint("（没有记录）");
            return;
        }
        for (AuditEvent event : events) {
            StringBuilder line = new StringBuilder();
            line.append(String.format("#%02d ", event.sequence()));
            line.append(TimeText.format(event.time())).append("  ");
            line.append(event.action().label());
            line.append("｜操作者 ").append(describeActor(event.actorId()));
            if (event.fromState() != null || event.toState() != null) {
                line.append("｜状态 ").append(event.fromState() == null ? "—" : event.fromState())
                        .append(" -> ").append(event.toState() == null ? "—" : event.toState());
            }
            if (event.reason() != null) {
                line.append("｜").append(event.reason());
            }
            io.hint(line.toString());
        }
    }

    private String describeActor(String actorId) {
        return app.userService().profileOf(actorId)
                .map(profile -> profile.displayName() + "（" + profile.id() + "）")
                .orElse(actorId);
    }

    private void doMessages() {
        while (!io.isInputClosed()) {
            List<MessageView> messages = app.messageService().myMessages(session);
            io.heading("站内消息");
            io.paragraph("未读 " + app.messageService().unreadCount(session) + " 条 · 全部 " + messages.size()
                    + " 条 · 仅展示与你相关的交易进展");
            if (messages.isEmpty()) {
                io.info("暂时没有消息，交易对方操作或预约超时后，会在这里留下提醒。");
                return;
            }
            Optional<Integer> choice = new PagedSelector(io, PAGE_SIZE).select(messages.size(), messages.size() + 1,
                    aliasesFor(messages), (start, end) -> views.showMessagePage(messages.subList(start, end), start), () -> {
                        io.menuItem(messages.size() + 1, "全部标为已读");
                        io.menuItem(0, "返回");
                    }, "输入消息序号或消息 ID 阅读");
            if (choice.isEmpty()) { return; }
            if (choice.get() == messages.size() + 1) {
                app.messageService().markAllRead(session);
                io.success("全部消息已标为已读。");
            } else {
                MessageView message = messages.get(choice.get() - 1);
                app.messageService().markRead(session, message.id());
                io.heading(message.title());
                io.field("订单", message.orderId());
                io.field("发生时间", message.timeText());
                io.paragraph(message.detail());
                io.menuItem(1, "查看关联订单");
                io.menuItem(0, "返回消息列表");
                Optional<Integer> open = io.readChoice("请选择：", 1);
                if (open.isPresent() && open.get() == 1) { handleOrder(message.orderId()); }
            }
        }
    }

    private void doExportOrders() {
        io.heading("导出订单 CSV");
        try {
            ExportResult result = app.exportService().exportOrders(session);
            io.success(result.describe());
            io.info("文件为 UTF-8 带 BOM、CRLF 行尾；导出只读取数据，不修改任何商品或订单。");
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void doConsistencyCheck() {
        io.heading("一致性检查与平台统计");
        CheckReport report;
        try {
            report = app.consistencyService().check(session);
        } catch (ServiceException error) {
            io.failure(error.getMessage());
            return;
        }
        for (CheckItem item : report.items()) {
            String tag = item.passed() ? io.positive("[通过]") : io.negative("[失败]");
            io.println(tag + " " + io.strong(item.code()) + " " + TerminalText.clean(item.description()));
            io.field("关联", item.relatedIds().isEmpty() ? "—" : item.relatedIds());
            if (!item.passed()) {
                io.field("原因", item.reason(), true);
            }
        }
        io.println(report.headline()
                + (report.allPassed() ? "（全部通过）" : "（存在失败项；检查只报告，不修改任何历史数据）"));
        io.blank();
        io.println("平台统计：");
        for (String line : report.summary().lines()) {
            io.hint(line);
        }
    }

    // ------------------------------------------------------------------
    // 我发布的商品
    // ------------------------------------------------------------------

    private void doMyListings() {
        io.heading("我发布的商品");
        io.menuItem(1, "发布新商品");
        io.menuItem(2, "管理已有商品（编辑 / 下架 / 重新提交）");
        io.menuItem(0, "返回");
        Optional<Integer> choice = io.readChoice("请选择：", 2);
        if (choice.isEmpty()) {
            return;
        }
        switch (choice.get()) {
            case 1 -> doPublish();
            case 2 -> doManageListing();
            default -> {
            }
        }
    }

    private void doPublish() {
        if (app.userService().myProfile(session).frozen()) {
            io.info("账号已冻结，不能发布新商品；可以继续处理已有订单。");
            return;
        }
        io.heading("发布商品");
        io.paragraph("必填项留空或输入 /back 取消本次发布；输入不合法时只重试当前项。");
        String title = forms.requiredText("标题（直接回车取消）：", "标题", Texts.TITLE_MAX);
        if (title == null) { return; }
        String category = forms.requiredText("类别（如 教材 / 数码 / 生活用品，回车取消）：", "类别", Texts.CATEGORY_MAX);
        if (category == null) { return; }
        String price = forms.money("价格（大于0，最多两位小数，回车取消）：", false);
        if (price == null) { return; }
        ConditionGrade condition = pickCondition();
        if (condition == null) { return; }
        Boolean hasDefect = forms.yesNo("是否存在已知缺陷？(y/n，回车取消)：", null);
        if (hasDefect == null) { return; }
        String defect = "";
        if (hasDefect) {
            defect = forms.requiredText("缺陷说明（必填，回车取消）：", "缺陷说明", Texts.DEFECT_MAX);
            if (defect == null) { return; }
        }
        String point = forms.requiredText("交接地点（回车取消）：", "交接地点", Texts.PICKUP_MAX);
        if (point == null) { return; }
        ListingView result = app.listingService().publish(session, title, category, price, condition, hasDefect, defect, point);
        io.success("商品 " + result.id() + " 已发布，状态：" + result.statusLabel() + "（审核通过后才会出现在可售列表）");
    }

    private void doManageListing() {
        List<ListingView> own = app.listingService().myListings(session);
        if (own.isEmpty()) {
            io.println("你还没有发布过商品。");
            return;
        }
        ListingView chosen = chooseFrom(own, views::renderListing, "输入编号选择商品").orElse(null);
        if (chosen == null) {
            return;
        }
        views.printListingDetail(chosen);
        io.println("可用操作：");
        io.menuItem(1, "修改内容（仅已下架商品，改完需重新提交审核）");
        io.menuItem(2, "下架 / 撤回");
        io.menuItem(3, "重新提交审核");
        io.menuItem(0, "返回");
        Optional<Integer> choice = io.readChoice("请选择：", 3);
        if (choice.isEmpty()) {
            return;
        }
        try {
            switch (choice.get()) {
                case 1 -> {
                    if (chosen.status() != ListingStatus.WITHDRAWN) {
                        io.info("只有已下架商品可以修改；可交易或待审核商品请先下架/撤回，预订或已售商品保留交易记录。");
                    } else if (app.userService().myProfile(session).frozen()) {
                        io.info("账号已冻结，不能修改商品内容；既有订单仍可履约。");
                    } else { doEditListing(chosen); }
                }
                case 2 -> {
                    app.listingService().withdraw(session, chosen.id());
                    io.success("已下架/撤回：" + chosen.id());
                }
                case 3 -> {
                    app.listingService().resubmit(session, chosen.id());
                    io.success("已重新提交审核：" + chosen.id());
                }
                default -> {
                }
            }
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void doEditListing(ListingView current) {
        io.paragraph("留空沿用原值；输入 /back 取消整个编辑，不保存已输入的部分。");
        String title = forms.editText("标题（原：" + current.title() + "）：", "标题", Texts.TITLE_MAX, current.title());
        if (title == null) { return; }
        String category = forms.editText("类别（原：" + current.category() + "）：", "类别", Texts.CATEGORY_MAX, current.category());
        if (category == null) { return; }
        String price = forms.editMoney("价格（原：" + current.priceText() + "）：", current.priceText());
        if (price == null) { return; }
        ConditionGrade condition = pickConditionOrDefault(current);
        if (condition == null) { return; }
        Boolean hasDefect = forms.yesNo("是否存在已知缺陷？(y/n，回车沿用：" + (current.hasDefect() ? "有" : "无") + ")：", current.hasDefect());
        if (hasDefect == null) { return; }
        String defect = "";
        if (hasDefect) {
            defect = current.hasDefect()
                    ? forms.editText("缺陷说明（回车沿用原说明）：", "缺陷说明", Texts.DEFECT_MAX, current.defectDisclosure())
                    : forms.requiredText("缺陷说明（必填，回车取消）：", "缺陷说明", Texts.DEFECT_MAX);
            if (defect == null) { return; }
        }
        String point = forms.editText("交接地点（原：" + current.pickupPoint() + "）：", "交接地点", Texts.PICKUP_MAX, current.pickupPoint());
        if (point == null) { return; }
        boolean changed = !title.equals(current.title()) || !category.equals(current.category())
                || !price.equals(current.priceText()) || condition != conditionOf(current)
                || hasDefect != current.hasDefect() || (hasDefect && !defect.equals(current.defectDisclosure()))
                || !point.equals(current.pickupPoint());
        if (!changed) { io.info("内容没有变化，未保存新版本。"); return; }
        ListingView updated = app.listingService().edit(session, current.id(), title, category, price,
                condition, hasDefect, defect, point);
        io.success("已修改，内容版本 v" + updated.version() + "，请重新提交审核。");
    }

    // ------------------------------------------------------------------
    // 我的资料
    // ------------------------------------------------------------------

    private void doMyProfile() {
        io.heading("我的资料");
        UserProfile profile = app.userService().myProfile(session);
        io.println("账号：" + profile.displayName() + "（" + profile.username() + "，" + profile.id() + "）");
        io.println("身份：" + profile.memberKindLabel() + "｜角色：" + profile.roleLabel()
                + "｜账号状态：" + profile.statusLabel());
        RatingSummary summary = app.reviewService().ratingSummary(profile.id());
        io.println("卖家评分：" + summary.describe());
        List<ReviewView> reviews = app.reviewService().visibleReviewsOfSeller(profile.id());
        for (ReviewView review : reviews) {
            io.hint(review.ratingStars() + " " + (review.content().isEmpty() ? "（未填写文字）" : review.content())
                    + " —— " + review.buyerName() + "，" + review.createdText());
        }
    }

    // ------------------------------------------------------------------
    // 管理员
    // ------------------------------------------------------------------

    private void doReviewQueue() {
        io.heading("待审核商品");
        List<ListingView> pending = app.listingService().allListings(session).stream()
                .filter(listing -> listing.status() == ListingStatus.PENDING_REVIEW)
                .toList();
        if (pending.isEmpty()) {
            io.println("当前没有待审核商品。");
            return;
        }
        ListingView chosen = chooseFrom(pending, views::renderListing, "输入编号选择商品").orElse(null);
        if (chosen == null) {
            return;
        }
        views.printListingDetail(chosen);
        io.menuItem(1, "审核通过（转为可售）");
        io.menuItem(2, "审核拒绝（转回已下架，需填写原因）");
        io.menuItem(0, "返回");
        Optional<Integer> choice = io.readChoice("请选择：", 2);
        if (choice.isEmpty()) {
            return;
        }
        try {
            if (choice.get() == 1) {
                app.listingService().approve(session, chosen.id());
                io.success("已审核通过：" + chosen.id());
            } else if (choice.get() == 2) {
                String reason = io.readRaw("拒绝原因：");
                if (reason == null || reason.isEmpty()) {
                    io.info("拒绝必须填写原因。");
                    return;
                }
                app.listingService().reject(session, chosen.id(), reason);
                io.success("已拒绝并下架：" + chosen.id());
            }
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void doAllListings() {
        io.heading("全部商品");
        List<ListingView> all = app.listingService().allListings(session);
        if (all.isEmpty()) {
            io.println("当前没有商品。");
            return;
        }
        ListingView chosen = chooseFrom(all, views::renderListing, "输入编号查看/处理").orElse(null);
        if (chosen == null) {
            return;
        }
        views.printListingDetail(chosen);
        if (chosen.status() != ListingStatus.AVAILABLE) {
            io.info("平台直接下架只允许「可售」商品：待审核请走审核拒绝，已预订或已售商品不能直接下架。");
            return;
        }
        Optional<Boolean> confirm = io.readYesNo("是否平台下架该商品？(y/n)：");
        if (confirm.isEmpty() || !confirm.get()) {
            return;
        }
        String reason = io.readRaw("下架原因：");
        if (reason == null || reason.isEmpty()) {
            io.info("下架必须填写原因。");
            return;
        }
        try {
            app.listingService().platformDelist(session, chosen.id(), reason);
            io.success("已下架：" + chosen.id() + "（原因已记入业务记录）");
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void doUserAdmin() {
        io.heading("用户管理");
        List<UserProfile> users = app.userService().listUsers(session);
        UserProfile chosen = chooseFrom(users,
                profile -> profile.id() + " " + profile.displayName() + "（" + profile.username() + "，"
                        + profile.roleLabel() + "，状态 " + profile.statusLabel() + "）",
                "输入编号选择账号").orElse(null);
        if (chosen == null) {
            return;
        }
        io.menuItem(1, "冻结账号（禁止新增交易，允许既有订单履约）");
        io.menuItem(2, "解冻账号");
        io.menuItem(0, "返回");
        Optional<Integer> choice = io.readChoice("请选择：", 2);
        if (choice.isEmpty()) {
            return;
        }
        try {
            if (choice.get() == 1) {
                UserProfile updated = app.userService().freeze(session, chosen.id());
                io.success(updated.displayName() + " 已冻结；其可售与待审核商品已自动下架。");
            } else if (choice.get() == 2) {
                UserProfile updated = app.userService().unfreeze(session, chosen.id());
                io.success(updated.displayName() + " 已解冻；旧商品不会自动上架，需卖家重新提交审核。");
            }
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    private void doAllOrders() {
        io.heading("全部订单");
        List<OrderView> orders = app.orderService().allOrders(session);
        if (orders.isEmpty()) {
            io.println("当前没有订单。");
            return;
        }
        OrderView chosen = chooseFrom(orders, views::renderOrder, "输入编号查看").orElse(null);
        if (chosen == null) {
            return;
        }
        views.printOrderDetail(chosen, session);
        printTimeline(chosen);
    }

    private void doReviewAdmin() {
        io.heading("评价管理");
        List<ReviewView> reviews = app.reviewService().allReviews(session);
        if (reviews.isEmpty()) {
            io.println("当前没有评价。");
            return;
        }
        ReviewView chosen = chooseFrom(reviews,
                review -> review.id() + " 订单 " + review.orderId() + "｜" + review.ratingStars()
                        + "｜" + review.visibilityLabel() + "｜"
                        + (review.content().isEmpty() ? "（未填写文字）" : review.content()),
                "输入编号选择评价").orElse(null);
        if (chosen == null) {
            return;
        }
        if (!chosen.visibility().equals(ReviewVisibility.VISIBLE)) {
            io.info("该评价已经处于隐藏状态。");
            return;
        }
        String reason = io.readRaw("隐藏原因（直接回车取消）：");
        if (reason == null || reason.isEmpty()) {
            return;
        }
        try {
            app.reviewService().hide(session, chosen.id(), reason);
            io.success("已隐藏评价 " + chosen.id() + "（原文保留，可见评价统计已重算）");
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 展示与选择
    // ------------------------------------------------------------------

    private <T> Optional<T> chooseFrom(List<T> items, Function<T, String> renderer, String prompt) {
        if (items.isEmpty()) { io.println("（没有可选项）"); return Optional.empty(); }
        Optional<Integer> choice = new PagedSelector(io, PAGE_SIZE).select(items.size(), items.size(), aliasesFor(items),
                (start, end) -> {
                    if (!views.showTablePage(items.subList(start, end), start)) {
                        for (int index = start; index < end; index++) {
                            io.paragraph(String.format("%3d) %s", index + 1, renderer.apply(items.get(index))));
                        }
                    }
                }, () -> { }, prompt + "，也可输入记录ID");
        return choice.map(index -> items.get(index - 1));
    }

    private Map<String, Integer> aliasesFor(List<?> items) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            String id = item instanceof ListingView value ? value.id()
                    : item instanceof OrderView value ? value.id()
                    : item instanceof UserProfile value ? value.id()
                    : item instanceof ReviewView value ? value.id()
                    : item instanceof MessageView value ? value.id()
                    : item instanceof MatchResult value ? value.listing().id() : "";
            if (!id.isEmpty()) { result.put(id.toUpperCase(Locale.ROOT), i + 1); }
        }
        return result;
    }

    private ConditionGrade pickCondition() {
        io.println("  1. 近新   2. 良好   3. 可用   0. 返回");
        Integer choice = forms.choice("选择成色（回车取消）：", 3, null);
        if (choice == null || choice == 0) { return null; }
        return switch (choice) { case 1 -> ConditionGrade.LIKE_NEW; case 2 -> ConditionGrade.GOOD; default -> ConditionGrade.USABLE; };
    }

    private ConditionGrade pickConditionOrDefault(ListingView current) {
        io.println("  1. 近新   2. 良好   3. 可用   0. 沿用原值（" + current.conditionLabel() + "）");
        Integer choice = forms.choice("选择成色（回车沿用）：", 3, 0);
        if (choice == null) { return null; }
        return switch (choice) { case 1 -> ConditionGrade.LIKE_NEW; case 2 -> ConditionGrade.GOOD;
            case 3 -> ConditionGrade.USABLE; default -> conditionOf(current); };
    }

    private ConditionGrade conditionOf(ListingView listing) {
        for (ConditionGrade grade : ConditionGrade.values()) {
            if (grade.label().equals(listing.conditionLabel())) {
                return grade;
            }
        }
        return ConditionGrade.GOOD;
    }

    private MemberKind pickMemberKind() {
        io.println("  1. 学生   2. 教师");
        Optional<Integer> choice = io.readChoice("选择身份（直接回车取消）：", 2);
        if (choice.isEmpty() || choice.get() == 0) {
            return null;
        }
        return choice.get() == 2 ? MemberKind.TEACHER : MemberKind.STUDENT;
    }

    /**
     * 子表单的选择结果。
     *
     * <p>需要区分「用户取消了本次输入」与「用户选择了不限/null 值」，因此不能只用 null 表达。
     */
    private record Selection<T>(boolean aborted, T value) {

        static <T> Selection<T> abort() {
            return new Selection<>(true, null);
        }

        static <T> Selection<T> ok(T value) {
            return new Selection<>(false, value);
        }
    }
}
