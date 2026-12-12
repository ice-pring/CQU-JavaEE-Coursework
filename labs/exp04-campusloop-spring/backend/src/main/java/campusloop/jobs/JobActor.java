package campusloop.jobs;

import campusloop.authorization.AccessSubject;
import campusloop.authorization.PolicyState;
import java.util.HashSet;
import java.util.Set;

// 任务只使用提交时有效的直接根角色，不依赖后来打开的会话或执行线程。
public record JobActor(long userId, Set<String> roots, String requestId) {
  public JobActor {
    roots = Set.copyOf(roots);
  }

  public AccessSubject subject() {
    return AccessSubject.session(userId, roots, requestId);
  }

  public static JobActor capture(PolicyState state, AccessSubject subject) {
    Set<String> roots = new HashSet<>(state.assignments().getOrDefault(subject.userId(), Set.of()));
    if (!subject.allRoles()) roots.retainAll(subject.roots());
    roots.removeIf(code -> !state.roles().get(code).enabled());
    return new JobActor(subject.userId(), roots, subject.requestId());
  }
}
