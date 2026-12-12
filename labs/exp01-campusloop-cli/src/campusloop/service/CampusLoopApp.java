package campusloop.service;

import campusloop.domain.Administrator;
import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.TargetType;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;
import campusloop.service.dto.TimeText;

import java.time.Clock;
import java.time.Duration;

/**
 * 应用装配入口：共享存储与各业务服务在这里统一创建，避免每个服务各自持有一套重复数据。
 *
 * <p>依赖方向：界面层只依赖本类暴露的服务；服务依赖领域对象、仓储与策略；领域对象不认识键盘或菜单。
 */
public final class CampusLoopApp {

    public static final String ADMINISTRATOR_ID = "U900";
    private final DataStore store;
    private final boolean demoMode;
    private final Clock clock;
    private final PasswordHasher passwordHasher;
    private final UserService userService;
    private final ListingService listingService;
    private final OrderService orderService;
    private final ReviewService reviewService;
    private final MatchService matchService;
    private final AuditService auditService;
    private final ConsistencyService consistencyService;
    private final ExportService exportService;
    private final MessageService messageService;

    private CampusLoopApp(DataStore store, Clock clock, Duration orderTimeout, boolean demoMode) {
        this.store = store;
        this.demoMode = demoMode;
        this.clock = clock;
        this.passwordHasher = new PasswordHasher();
        this.userService = new UserService(store, clock, passwordHasher, demoMode);
        this.listingService = new ListingService(store, clock);
        this.orderService = new OrderService(store, clock, orderTimeout);
        this.reviewService = new ReviewService(store, clock);
        this.matchService = new MatchService(store, clock);
        this.auditService = new AuditService(store, clock);
        this.consistencyService = new ConsistencyService(store, clock);
        this.exportService = new ExportService(store, clock);
        this.messageService = new MessageService(store, clock);
    }

    /** 创建一个空的应用实例，使用指定时钟与默认预约时限。 */
    public static CampusLoopApp createFresh(Clock clock) {
        return createFresh(clock, OrderService.DEFAULT_ORDER_TIMEOUT);
    }

    /** 创建一个空的应用实例，使用指定时钟与指定预约时限（超时时长可配置，便于测试与演示）。 */
    public static CampusLoopApp createFresh(Clock clock, Duration orderTimeout) {
        return new CampusLoopApp(new DataStore(), clock, orderTimeout, false);
    }

    /** 演示模式须在装配时显式开启，不能靠界面显示开关授予快捷登录。 */
    public static CampusLoopApp createDemo(Clock clock, Duration orderTimeout) {
        return new CampusLoopApp(new DataStore(), clock, orderTimeout, true);
    }

    public static CampusLoopApp createDemo(Clock clock) {
        return createDemo(clock, OrderService.DEFAULT_ORDER_TIMEOUT);
    }

    /**
     * 普通启动先初始化唯一管理员，再开放普通注册。只创建新应用，不提供提升现有用户角色的入口。
     * 管理员口令由本次启动者设置，不使用演示口令。
     */
    public static CampusLoopApp createInitialized(Clock clock, Duration orderTimeout,
                                                 String administratorPassword) {
        PasswordHasher.requireAcceptable(administratorPassword);
        CampusLoopApp app = createFresh(clock, orderTimeout);
        WorkCopy work = app.store.beginWorkCopy();
        Administrator admin = new Administrator(ADMINISTRATOR_ID, "admin", "系统管理员");
        work.saveUser(admin);
        work.saveCredential(admin.id(), app.passwordHasher.hash(administratorPassword));
        work.appendEvent(clock.instant(), AuditEvent.SYSTEM_ACTOR, AuditAction.REGISTER,
                TargetType.USER, admin.id(), null, null, null, admin.status().label(),
                "普通启动：初始化管理员，口令由本次启动者设置", 0);
        app.store.commit(work);
        return app;
    }

    /** 创建一个空的应用实例，使用 Asia/Shanghai 时区的系统时钟。 */
    public static CampusLoopApp createFresh() {
        return createFresh(defaultClock());
    }

    /** 业务默认时钟：系统时钟 + Asia/Shanghai。 */
    public static Clock defaultClock() {
        return Clock.system(TimeText.ZONE);
    }

    public DataStore store() {
        return store;
    }

    public boolean isDemoMode() {
        return demoMode;
    }

    public Clock clock() {
        return clock;
    }

    public UserService userService() {
        return userService;
    }

    public ListingService listingService() {
        return listingService;
    }

    public OrderService orderService() {
        return orderService;
    }

    public ReviewService reviewService() {
        return reviewService;
    }

    public MatchService matchService() {
        return matchService;
    }

    public AuditService auditService() {
        return auditService;
    }

    public ConsistencyService consistencyService() {
        return consistencyService;
    }

    public ExportService exportService() {
        return exportService;
    }

    public MessageService messageService() {
        return messageService;
    }

    /**
     * 口令派生器。
     *
     * <p>只有演示数据装载（{@code --demo}）需要它来为内置管理员生成口令资料；
     * 普通注册与登录都走 {@link UserService}，界面层不使用本方法。
     */
    public PasswordHasher passwordHasher() {
        return passwordHasher;
    }
}
