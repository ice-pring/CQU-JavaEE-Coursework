package campusloop.domain;

import java.util.Objects;
import java.util.Set;

/**
 * 账号抽象基类：封装 ID、登录名、显示名与账号状态等共性。
 *
 * <p>ID 与登录名不可变；状态只通过受校验的 {@link #freeze()} / {@link #unfreeze()} 修改。
 * 密码相关资料不保存在领域对象里，也不进入任何展示 DTO。
 * 能力集合由子类决定（多态），但权限判断永远由服务层再校验一次。
 */
public abstract class User implements Identifiable {

    private final String id;
    private final String username;
    private final String displayName;
    private AccountStatus status;

    protected User(String id, String username, String displayName, AccountStatus status) {
        this.id = Texts.requireNonBlank(id, "用户ID", Texts.ID_MAX);
        this.username = Texts.requireNonBlank(username, "登录名", Texts.USERNAME_MAX);
        this.displayName = Texts.requireNonBlank(displayName, "显示名", Texts.DISPLAY_NAME_MAX);
        this.status = Objects.requireNonNull(status, "账号状态不能为空");
    }

    @Override
    public final String id() {
        return id;
    }

    public final String username() {
        return username;
    }

    public final String displayName() {
        return displayName;
    }

    public final AccountStatus status() {
        return status;
    }

    public final boolean isFrozen() {
        return status.isFrozen();
    }

    /** 该账号具备的能力集合，由具体子类决定，返回只读集合。 */
    public abstract Set<Capability> capabilities();

    /**
     * 生成一份独立的深拷贝，供仓储的工作副本使用。
     *
     * <p>子类负责复制自己的附加资料；账号状态与能力由子类实现保证一致。
     */
    public abstract User deepCopy();

    public final boolean hasCapability(Capability capability) {
        return capabilities().contains(Objects.requireNonNull(capability, "能力不能为空"));
    }

    /** 账号是否允许被冻结。管理员返回 false（见 PLAN 3.2 权限矩阵）。 */
    public boolean isFreezable() {
        return true;
    }

    /**
     * 冻结账号。
     *
     * @return 状态确实发生变化返回 true；已经冻结返回 false（重复操作不产生新事件）
     * @throws IllegalStateException 账号本身不可冻结（管理员）
     */
    public boolean freeze() {
        if (!isFreezable()) {
            throw new IllegalStateException("管理员账号不可冻结");
        }
        if (status.isFrozen()) {
            return false;
        }
        status = AccountStatus.FROZEN;
        return true;
    }

    /**
     * 解冻账号。解冻不自动重新上架商品，需要卖家重新提交审核（见 PLAN 3.2）。
     *
     * @return 状态确实发生变化返回 true；本来就正常返回 false
     */
    public boolean unfreeze() {
        if (!status.isFrozen()) {
            return false;
        }
        status = AccountStatus.ACTIVE;
        return true;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + id + " " + username + " " + status.label() + "]";
    }
}
