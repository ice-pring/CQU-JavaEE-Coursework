package campusloop.service;

import campusloop.domain.Capability;
import campusloop.domain.User;
import campusloop.repository.DataStore;

import java.util.Objects;
import java.util.Set;

/**
 * 已认证会话。
 *
 * <p>构造器不可公开调用，签发方法同样只在服务包内可见：
 * 只有服务层在真正校验过登录名与口令之后才能签发会话。
 * 界面层与测试都无法自己构造一个「管理员会话」来绕过登录，因此服务层不需要相信调用方传入的角色。
 */
public final class AuthenticatedSession {

    private final String userId;
    private final String username;
    private final String displayName;
    private final Set<Capability> capabilities;
    private final DataStore issuer;

    private AuthenticatedSession(String userId, String username, String displayName,
                                 Set<Capability> capabilities, DataStore issuer) {
        this.userId = userId;
        this.username = username;
        this.displayName = displayName;
        this.capabilities = Set.copyOf(capabilities);
        this.issuer = Objects.requireNonNull(issuer, "会话签发存储不能为空");
    }

    /** 由服务层在认证成功后签发。 */
    static AuthenticatedSession issue(User user, DataStore issuer) {
        Objects.requireNonNull(user, "用户不能为空");
        return new AuthenticatedSession(user.id(), user.username(), user.displayName(), user.capabilities(), issuer);
    }

    /** 同名、同ID账号在另一应用实例中也不能复用本会话。 */
    boolean isIssuedBy(DataStore store) {
        return issuer == store;
    }

    public String userId() {
        return userId;
    }

    public String username() {
        return username;
    }

    public String displayName() {
        return displayName;
    }

    public Set<Capability> capabilities() {
        return capabilities;
    }

    public boolean hasCapability(Capability capability) {
        return capabilities.contains(capability);
    }

    public boolean isAdministrator() {
        return capabilities.contains(Capability.ADMIN);
    }

    public String roleLabel() {
        return isAdministrator() ? "管理员" : "校园用户（可买可卖）";
    }

    @Override
    public String toString() {
        return displayName + "(" + username + ")";
    }
}
