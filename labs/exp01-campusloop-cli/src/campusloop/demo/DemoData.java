package campusloop.demo;

import campusloop.domain.Administrator;
import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.ConditionGrade;
import campusloop.domain.MemberKind;
import campusloop.domain.TargetType;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;
import campusloop.service.AuthenticatedSession;
import campusloop.service.CampusLoopApp;
import campusloop.service.dto.UserProfile;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 演示数据。
 *
 * <p>构成：1 个管理员、4 个校园用户（其中 1 名教师）、15 件商品（含 2 件待审核）。
 * 校园用户与商品**全部通过真实服务流程**创建（注册 → 发布 → 审核），
 * 因此演示数据里的状态之间不存在手工编造的矛盾。
 *
 * <p>管理员不能通过普通注册创建，因此这里直接写入存储，并在审计事件里明确标注这是演示账号。
 * 演示口令统一为 {@value #PASSWORD}，仅供课堂演示，不代表真实口令策略。
 */
public final class DemoData {

    /** 演示账号统一口令。 */
    public static final String PASSWORD = "demo123";

    /** 内置管理员账号。 */
    public static final String ADMIN_ID = "U900";

    /** 快捷登录可选账号（顺序即菜单顺序）。 */
    public static final List<String> QUICK_LOGIN_IDS = List.of(ADMIN_ID, "U001", "U002", "U003", "U004");

    private DemoData() {
    }

    /** 把演示数据装载进应用（会真的调用注册、发布、审核服务）。 */
    public static void seed(CampusLoopApp app) {
        if (!app.isDemoMode()) {
            throw new IllegalStateException("演示数据只能装载到显式创建的演示应用");
        }
        createAdministrator(app);
        List<String> memberIds = createCampusMembers(app);
        publishListings(app, memberIds);
    }

    private static void createAdministrator(CampusLoopApp app) {
        DataStore store = app.store();
        Instant now = app.clock().instant();
        WorkCopy work = store.beginWorkCopy();
        Administrator admin = new Administrator(ADMIN_ID, "admin", "系统管理员");
        work.saveUser(admin);
        work.saveCredential(ADMIN_ID, app.passwordHasher().hash(PASSWORD));
        work.appendEvent(now, AuditEvent.SYSTEM_ACTOR, AuditAction.REGISTER, TargetType.USER, ADMIN_ID,
                null, null, null, admin.status().label(),
                "演示数据：内置管理员账号（普通注册不能创建管理员）", 0);
        store.commit(work);
    }

    private static List<String> createCampusMembers(CampusLoopApp app) {
        List<String> ids = new ArrayList<>();
        ids.add(app.userService().register("stu001", PASSWORD, "张小北", MemberKind.STUDENT).id());
        ids.add(app.userService().register("stu002", PASSWORD, "李思彤", MemberKind.STUDENT).id());
        ids.add(app.userService().register("tea003", PASSWORD, "王老师", MemberKind.TEACHER).id());
        ids.add(app.userService().register("stu004", PASSWORD, "陈默", MemberKind.STUDENT).id());
        return ids;
    }

    private static void publishListings(CampusLoopApp app, List<String> memberIds) {
        AuthenticatedSession adminSession = app.userService().demoLoginAs(ADMIN_ID);
        for (SeedListing seed : seeds(memberIds)) {
            AuthenticatedSession sellerSession = app.userService().demoLoginAs(seed.sellerId());
            String listingId = app.listingService()
                    .publish(sellerSession, seed.title(), seed.category(), seed.price(), seed.condition(),
                            seed.hasDefect(), seed.defectDescription(), seed.pickupPoint())
                    .id();
            if (seed.approved()) {
                app.listingService().approve(adminSession, listingId);
            }
        }
    }

    /**
     * 15 件商品，覆盖不同类别、价格、成色、交接地点与缺陷情况，并保留 2 件待审核商品用于演示审核流程。
     */
    private static List<SeedListing> seeds(List<String> memberIds) {
        String first = memberIds.get(0);
        String second = memberIds.get(1);
        String third = memberIds.get(2);
        String fourth = memberIds.get(3);
        return List.of(
                new SeedListing(first, "二手通勤自行车", "交通工具", "200.00", ConditionGrade.GOOD,
                        false, "", "东区宿舍门口", true),
                new SeedListing(first, "数据结构教材（第2版）", "教材", "25.50", ConditionGrade.GOOD,
                        false, "", "图书馆一楼", true),
                new SeedListing(second, "蓝牙耳机（半入耳）", "数码", "99.99", ConditionGrade.LIKE_NEW,
                        false, "", "西区食堂", true),
                new SeedListing(second, "护眼台灯", "生活用品", "39.00", ConditionGrade.USABLE,
                        true, "灯罩有轻微划痕，功能正常", "东区宿舍门口", true),
                new SeedListing(third, "羽毛球拍一对", "运动", "88.00", ConditionGrade.GOOD,
                        false, "", "体育馆门口", true),
                new SeedListing(third, "民谣吉他（41寸）", "乐器", "350.00", ConditionGrade.USABLE,
                        true, "琴弦有锈迹，需要自行更换", "南门快递点", true),
                new SeedListing(fourth, "科学计算器", "数码", "60.00", ConditionGrade.LIKE_NEW,
                        false, "", "教学楼A座", true),
                new SeedListing(fourth, "保温杯（500ml）", "生活用品", "20.00", ConditionGrade.GOOD,
                        false, "", "西区食堂", true),
                new SeedListing(first, "考研英语历年真题", "教材", "45.00", ConditionGrade.USABLE,
                        true, "前 30 页有铅笔笔记", "图书馆一楼", true),
                new SeedListing(second, "收纳箱（大号）", "生活用品", "30.00", ConditionGrade.GOOD,
                        false, "", "东区宿舍门口", true),
                new SeedListing(third, "篮球（7号）", "运动", "55.00", ConditionGrade.USABLE,
                        false, "", "体育馆门口", true),
                new SeedListing(fourth, "机械键盘（青轴）", "数码", "180.00", ConditionGrade.GOOD,
                        true, "W 键键帽有轻微磨损", "教学楼A座", true),
                new SeedListing(first, "折叠小书桌", "生活用品", "15.00", ConditionGrade.GOOD,
                        false, "", "东区宿舍门口", true),
                new SeedListing(second, "钢笔（F尖）", "数码", "12.50", ConditionGrade.LIKE_NEW,
                        false, "", "西区食堂", false),
                new SeedListing(third, "羽毛球鞋（42码）", "运动", "120.00", ConditionGrade.GOOD,
                        true, "鞋底有正常磨损", "体育馆门口", false));
    }

    /** 一件演示商品的定义。 */
    private record SeedListing(String sellerId,
                               String title,
                               String category,
                               String price,
                               ConditionGrade condition,
                               boolean hasDefect,
                               String defectDescription,
                               String pickupPoint,
                               boolean approved) {
    }

    /** 演示账号一览，供界面提示。 */
    public static List<String> describeQuickAccounts(CampusLoopApp app) {
        List<String> lines = new ArrayList<>();
        for (String userId : QUICK_LOGIN_IDS) {
            UserProfile profile = app.userService().profileOf(userId).orElse(null);
            if (profile != null) {
                lines.add(profile.id() + "  " + profile.displayName() + "（" + profile.username()
                        + "，" + profile.memberKindLabel() + "/" + profile.roleLabel() + "）");
            }
        }
        return List.copyOf(lines);
    }
}
