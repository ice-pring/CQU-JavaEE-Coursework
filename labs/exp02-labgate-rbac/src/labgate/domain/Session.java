package labgate.domain;

import java.util.Set;

/** allRoles 表示每次请求激活当前仍获分配的所有角色；任务复制本对象而非读取全局登录状态。 */
public record Session(String userId, Set<String> activeRoles, boolean allRoles) {
  public Session {
    activeRoles = Set.copyOf(activeRoles);
  }

  public static Session all(String userId) {
    return new Session(userId, Set.of(), true);
  }

  public static Session selected(String userId, Set<String> roles) {
    return new Session(userId, roles, false);
  }
}
