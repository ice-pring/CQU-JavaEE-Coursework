package campusloop.domain;

import java.util.Objects;
import java.util.Set;

/**
 * 校园用户：同时具备买家与卖家能力的普通账号。
 *
 * <p>某笔订单里到底是买家还是卖家，由订单记录中的 ID 决定，不由此对象的身份资料决定。
 * 普通注册只能创建本类型账号，不能创建管理员。
 */
public final class CampusMember extends User {

    private static final Set<Capability> CAPABILITIES = Set.of(Capability.BUYER, Capability.SELLER);

    private final MemberKind kind;

    public CampusMember(String id, String username, String displayName, MemberKind kind) {
        super(id, username, displayName, AccountStatus.ACTIVE);
        this.kind = Objects.requireNonNull(kind, "身份类型不能为空");
    }

    public MemberKind kind() {
        return kind;
    }

    @Override
    public Set<Capability> capabilities() {
        return CAPABILITIES;
    }

    @Override
    public User deepCopy() {
        CampusMember copy = new CampusMember(id(), username(), displayName(), kind);
        if (isFrozen()) {
            copy.freeze();
        }
        return copy;
    }
}
