package campusloop.service.dto;

import campusloop.domain.Capability;
import campusloop.domain.CampusMember;
import campusloop.domain.User;

/**
 * 用户资料的只读展示对象。
 *
 * <p>刻意不包含任何口令资料：{@code Credential} 只存在于存储层，从不进入展示对象。
 */
public record UserProfile(String id,
                          String username,
                          String displayName,
                          String roleLabel,
                          String memberKindLabel,
                          String statusLabel,
                          boolean frozen) {

    public static UserProfile of(User user) {
        String kindLabel = user instanceof CampusMember member ? member.kind().label() : "—";
        return new UserProfile(
                user.id(),
                user.username(),
                user.displayName(),
                user.hasCapability(Capability.ADMIN) ? "管理员" : "校园用户",
                kindLabel,
                user.status().label(),
                user.isFrozen());
    }
}
