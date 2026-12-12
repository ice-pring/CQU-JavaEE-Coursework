package campusloop.domain;

import java.util.Set;

/**
 * 管理员：只有 ADMIN 能力，不参与普通交易。
 *
 * <p>管理员可以审核、下架、冻结账号、隐藏违规评价，但不能代替用户改商品内容、
 * 不能代替卖家履约、不能代替买家确认。
 */
public final class Administrator extends User {

    private static final Set<Capability> CAPABILITIES = Set.of(Capability.ADMIN);

    public Administrator(String id, String username, String displayName) {
        super(id, username, displayName, AccountStatus.ACTIVE);
    }

    @Override
    public Set<Capability> capabilities() {
        return CAPABILITIES;
    }

    @Override
    public boolean isFreezable() {
        return false;
    }

    @Override
    public User deepCopy() {
        // 管理员不可冻结，因此没有额外的状态需要复制。
        return new Administrator(id(), username(), displayName());
    }
}
