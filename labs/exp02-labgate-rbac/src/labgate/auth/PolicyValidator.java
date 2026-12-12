package labgate.auth;

import java.util.*;
import labgate.core.*;
import labgate.domain.*;

/** 修改后、提交前统一验证，涵盖经继承获得的角色。 */
public final class PolicyValidator {
  private final AuthorizationEngine engine;

  public PolicyValidator(AuthorizationEngine engine) {
    this.engine = engine;
  }

  public void validate(PolicyState p) {
    Set<String> finished = new HashSet<>();
    for (String id : p.roles().keySet()) visit(id, p, new HashSet<>(), finished);
    for (User user : p.users().values()) {
      Set<String> roles = p.effectiveRoles(Session.all(user.id()));
      for (var pair : p.conflicts())
        Checks.require(
            !roles.containsAll(pair), "ROLE_CONFLICT", "用户 " + user.name() + " 的角色组合违反互斥约束。");
    }
    Checks.require(
        p.users().values().stream()
            .anyMatch(
                u ->
                    engine.decide(p, Session.all(u.id()), "iam:manage", Target.global()).allowed()),
        "LAST_ADMIN",
        "本次修改会使系统失去最后一个有效权限管理员。");
  }
  /** path识别当前递归路径上的环，done复用已经完成校验的分支。 */
  private void visit(String id, PolicyState p, Set<String> path, Set<String> done) {
    if (done.contains(id)) return;
    Checks.require(path.add(id), "ROLE_CYCLE", "角色继承不能形成循环。");
    for (String child : p.children().getOrDefault(id, Set.of())) visit(child, p, path, done);
    path.remove(id);
    done.add(id);
  }
}
