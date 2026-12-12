package campusloop.authorization;

import java.util.Set;
import java.util.UUID;

// 请求持有直接激活角色；每次判定再与当前分配关系求交，撤销的角色立即失效。
public record AccessSubject(long userId, Set<String> roots, boolean allRoles, String requestId) {
  public AccessSubject {
    roots = Set.copyOf(roots);
  }

  public static AccessSubject session(long user, Set<String> roots, String request) {
    return new AccessSubject(user, roots, false, request);
  }

  // 常规调用使用当前分配的角色；显式子集供受理任务与授权引擎的范围复核使用。
  public static AccessSubject assigned(long user) {
    return new AccessSubject(user, Set.of(), true, UUID.randomUUID().toString());
  }
}
