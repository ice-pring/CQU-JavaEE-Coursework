package campusloop.authorization;

import campusloop.application.BusinessException;
import java.util.HashSet;
import java.util.Set;

// 治理修改后统一验证继承环、继承后的互斥和最后一个有效管理员。
public final class PolicyValidator {
  public void validate(PolicyState state) {
    Set<String> done = new HashSet<>();
    // 先验证继承图无环，之后才能可靠计算每个账号的有效角色集合。
    for (String role : state.roles().keySet()) visit(role, state, new HashSet<>(), done);
    // 互斥规则针对继承后的有效角色生效，不只检查账号直接绑定的角色。
    for (long user : state.users().keySet()) {
      Set<String> roles = state.effective(AccessSubject.assigned(user));
      for (Set<String> pair : state.mutexes())
        if (roles.containsAll(pair))
          throw new BusinessException(
              409, "“" + state.users().get(user).name() + "”的角色继承组合违反互斥约束。");
    }
    // 策略更新必须至少留下一个仍能管理系统权限的账号。
    if (state.users().values().stream()
        .noneMatch(
            user ->
                AccessControl.allows(
                    state,
                    AccessSubject.assigned(user.id()),
                    Permission.IAM,
                    AccessTarget.system())))
      throw new BusinessException(409, "本次变更会使系统失去最后一个有效权限管理员。");
  }

  private void visit(String role, PolicyState state, Set<String> path, Set<String> done) {
    if (done.contains(role)) return;
    if (!path.add(role)) throw new BusinessException(409, "角色继承形成了循环，请调整父角色。");
    for (String parent : state.parents().getOrDefault(role, Set.of()))
      visit(parent, state, path, done);
    path.remove(role);
    done.add(role);
  }
}
