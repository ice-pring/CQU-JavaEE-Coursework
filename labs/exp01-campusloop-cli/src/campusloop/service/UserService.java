package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.CampusMember;
import campusloop.domain.Credential;
import campusloop.domain.Listing;
import campusloop.domain.ListingStatus;
import campusloop.domain.MemberKind;
import campusloop.domain.Texts;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;
import campusloop.service.dto.UserProfile;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 用户服务：注册、登录、资料查看，以及管理员的用户列表与冻结/解冻。
 *
 * <p>冻结/解冻是典型的联动变更：账号状态与该卖家的商品状态必须在同一次提交里完成，
 * 冻结时把「可售」「待审核」商品转为已下架，已预订与已售商品保持不变。
 */
public final class UserService extends BaseService {

    private final PasswordHasher hasher;
    private final boolean demoMode;

    UserService(DataStore store, Clock clock, PasswordHasher hasher, boolean demoMode) {
        super(store, clock);
        this.hasher = Objects.requireNonNull(hasher, "口令派生器不能为空");
        this.demoMode = demoMode;
    }

    /**
     * 普通注册。只能创建校园用户（同时具备买家与卖家能力），不存在创建管理员的参数。
     *
     * @throws ValidationException   登录名、显示名或口令不合法
     * @throws BusinessRuleException 登录名已被占用
     */
    public UserProfile register(String username, String password, String displayName, MemberKind kind) {
        Objects.requireNonNull(kind, "身份类型不能为空");
        String normalizedUsername = validateInput(() -> Texts.requireNonBlank(username, "登录名", Texts.USERNAME_MAX));
        String normalizedDisplayName = validateInput(() -> Texts.requireNonBlank(displayName, "显示名", Texts.DISPLAY_NAME_MAX));
        PasswordHasher.requireAcceptable(password);
        if (store.users().findFirst(user -> user.username().equalsIgnoreCase(normalizedUsername)).isPresent()) {
            throw new BusinessRuleException("登录名 " + normalizedUsername + " 已被占用");
        }

        WorkCopy work = store.beginWorkCopy();
        String userId = work.nextUserId();
        CampusMember member = new CampusMember(userId, normalizedUsername, normalizedDisplayName, kind);
        work.saveUser(member);
        work.saveCredential(userId, hasher.hash(password));
        recordUserEvent(work, userId, AuditAction.REGISTER, member, null, member.status().label(),
                "自助注册：" + kind.label() + "身份，同时具备买卖能力");
        commit(work);
        return UserProfile.of(member);
    }

    /**
     * 登录。登录名或口令不正确时给出同一条提示，不区分是哪一个错。
     *
     * <p>冻结账号允许登录：冻结只禁止新增交易，既有订单仍要履约。
     */
    public AuthenticatedSession login(String username, String password) {
        if (username == null || username.trim().isEmpty()) {
            throw new ValidationException("登录名不能为空");
        }
        if (password == null || password.isEmpty()) {
            throw new ValidationException("密码不能为空");
        }
        User user = store.users()
                .findFirst(candidate -> candidate.username().equalsIgnoreCase(username.trim()))
                .orElseThrow(() -> new AuthorizationException("登录名或密码不正确"));
        Credential credential = store.credentialOf(user.id())
                .orElseThrow(() -> new AuthorizationException("登录名或密码不正确"));
        if (!hasher.matches(password, credential)) {
            throw new AuthorizationException("登录名或密码不正确");
        }
        return AuthenticatedSession.issue(user, store);
    }

    /**
     * 演示模式快捷登录：只按用户 ID 签发会话，不校验口令。
     *
     * <p>仅供显式创建的演示实例及测试夹具使用；普通实例在服务层直接拒绝，
     * 因而绕过菜单也不能只凭用户ID获得会话。
     */
    public AuthenticatedSession demoLoginAs(String userId) {
        if (!demoMode) {
            throw new AuthorizationException("普通模式不允许演示快捷登录，请使用登录名和密码");
        }
        User user = store.users().findById(userId)
                .orElseThrow(() -> new NotFoundException("演示账号 " + userId + " 不存在"));
        return AuthenticatedSession.issue(user, store);
    }

    public UserProfile myProfile(AuthenticatedSession session) {
        return UserProfile.of(requireActor(session));
    }

    /**
     * 按 ID 查询公开资料（ID、登录名、显示名、角色、状态）。
     *
     * <p>不含任何口令资料；演示模式用它显示快捷登录账号，商品列表也用它显示卖家名。
     */
    public Optional<UserProfile> profileOf(String userId) {
        return store.users().findById(userId).map(UserProfile::of);
    }

    /** 管理员查看用户列表。 */
    public List<UserProfile> listUsers(AuthenticatedSession session) {
        requireAdmin(session, "查看用户列表");
        return store.users().findAll().stream().map(UserProfile::of).toList();
    }

    /**
     * 冻结账号：禁止新增交易，允许既有订单履约。
     *
     * <p>联动处理该卖家的商品：可售、待审核转为已下架；已预订、已售保持不变。
     * 不能冻结管理员。
     */
    public UserProfile freeze(AuthenticatedSession session, String targetUserId) {
        WorkCopy work = store.beginWorkCopy();
        User admin = requireAdmin(work, session, "冻结账号");
        User target = requireUser(work, targetUserId);
        if (!target.isFreezable()) {
            throw new BusinessRuleException("管理员账号不可冻结");
        }
        if (target.isFrozen()) {
            throw new BusinessRuleException(target.displayName() + " 已经处于冻结状态");
        }
        String fromState = target.status().label();
        applyRule(() -> target.freeze());
        work.saveUser(target);
        recordUserEvent(work, admin.id(), AuditAction.FREEZE_ACCOUNT, target, fromState, target.status().label(),
                "冻结：禁止新增交易，既有订单仍可履约");

        List<Listing> affected = work.listings().findAllBy(listing ->
                listing.sellerId().equals(target.id())
                        && (listing.status() == ListingStatus.AVAILABLE
                        || listing.status() == ListingStatus.PENDING_REVIEW));
        for (Listing listing : affected) {
            String listingFrom = listing.status().label();
            applyRule(() -> listing.withdraw());
            work.saveListing(listing);
            recordListingEvent(work, admin.id(), AuditAction.WITHDRAW_LISTING, listing,
                    listingFrom, listing.status().label(), "卖家账号被冻结，商品自动下架");
        }
        commit(work);
        return UserProfile.of(target);
    }

    /** 解冻账号。不会自动重新上架旧商品，需要卖家重新提交审核。 */
    public UserProfile unfreeze(AuthenticatedSession session, String targetUserId) {
        WorkCopy work = store.beginWorkCopy();
        User admin = requireAdmin(work, session, "解冻账号");
        User target = requireUser(work, targetUserId);
        if (!target.isFrozen()) {
            throw new BusinessRuleException(target.displayName() + " 当前不是冻结状态");
        }
        String fromState = target.status().label();
        applyRule(() -> target.unfreeze());
        work.saveUser(target);
        recordUserEvent(work, admin.id(), AuditAction.UNFREEZE_ACCOUNT, target, fromState, target.status().label(),
                "解冻：不自动重新上架旧商品，需卖家重新提交审核");
        commit(work);
        return UserProfile.of(target);
    }
}
