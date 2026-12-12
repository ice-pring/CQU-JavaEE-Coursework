package campusloop.authorization;

import java.util.Comparator;

// 稳定排序的治理证据，明确排除密码散列、会话凭据和个人简介。
public final class PolicyEvidence {
  private PolicyEvidence() {}

  public static String describe(PolicyState state) {
    var text = new StringBuilder();
    for (var role :
        state.roles().values().stream()
            .sorted(Comparator.comparing(PolicyState.Role::code))
            .toList()) {
      text.append("角色 ")
          .append(role.code())
          .append(" / ")
          .append(role.label())
          .append(role.enabled() ? " [启用]" : " [停用]")
          .append('\n');
      text.append("  继承：")
          .append(
              String.join(
                  ",",
                  state.parents().getOrDefault(role.code(), java.util.Set.of()).stream()
                      .sorted()
                      .toList()))
          .append('\n');
    }
    for (Grant grant :
        state.grants().stream()
            .sorted(
                Comparator.comparing(Grant::role)
                    .thenComparing(g -> g.permission().code())
                    .thenComparing(Grant::scope)
                    .thenComparing(Grant::reference))
            .toList())
      text.append("授权 ")
          .append(grant.role())
          .append(" / ")
          .append(grant.permission().code())
          .append(" / ")
          .append(grant.scope())
          .append(" / ")
          .append(grant.reference())
          .append('\n');
    for (var user :
        state.users().values().stream()
            .sorted(Comparator.comparingLong(campusloop.domain.UserAccount::id))
            .toList())
      text.append("账号 #")
          .append(user.id())
          .append(' ')
          .append(user.name())
          .append(" 启用=")
          .append(user.enabled())
          .append(" 冻结=")
          .append(user.frozen())
          .append(" 分配=")
          .append(
              String.join(
                  ",",
                  state.assignments().getOrDefault(user.id(), java.util.Set.of()).stream()
                      .sorted()
                      .toList()))
          .append(" 管理校区=")
          .append(
              String.join(
                  ",",
                  state.campuses().getOrDefault(user.id(), java.util.Set.of()).stream()
                      .sorted()
                      .toList()))
          .append('\n');
    for (var pair : state.mutexes())
      text.append("互斥 ").append(String.join(" / ", pair.stream().sorted().toList())).append('\n');
    return text.toString();
  }
}
