package campusloop.authorization;

import campusloop.application.BusinessException;
import campusloop.persistence.Database;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

// 页面能力只负责呈现；服务在各自事务内再次读取当前策略并授权具体目标。
public final class AccessControl {
  private static final AuthorizationEngine ENGINE = new AuthorizationEngine();
  private final Database database;
  private final Clock clock;

  public AccessControl(Database database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  public static AuthorizationEngine.Decision require(
      Connection c, AccessSubject subject, Permission permission, AccessTarget target)
      throws SQLException {
    return require(PolicyState.actor(c, subject.userId()), subject, permission, target);
  }

  // 同一事务已装载策略时复用该不可变视图，保持批量判定的版本一致。
  public static AuthorizationEngine.Decision require(
      PolicyState state, AccessSubject subject, Permission permission, AccessTarget target) {
    var decision = ENGINE.decide(state, subject, permission, target);
    if (!decision.allowed()) throw new AccessDenied(decision, permission, target);
    return decision;
  }

  public static PolicyState policy(Connection c, AccessSubject subject, Permission permission)
      throws SQLException {
    PolicyState state = PolicyState.actor(c, subject.userId());
    var decision = ENGINE.decide(state, subject, permission, AccessTarget.entryPoint());
    if (!decision.allowed())
      throw new AccessDenied(decision, permission, AccessTarget.entryPoint());
    return state;
  }

  // 把有效授予转换为数据库查询条件，限制批量读取的行范围。
  public static ScopePolicies.Predicate scope(
      Connection c, AccessSubject subject, Permission permission, ScopePolicies.Columns columns)
      throws SQLException {
    return ScopePolicies.union(policy(c, subject, permission), subject, permission, columns);
  }

  public static boolean listingVisible(
      Connection c, AccessSubject subject, campusloop.domain.Listing listing) throws SQLException {
    if ("DELETED".equals(listing.status())) return false;
    // 保留预订和成交商品的公开详情入口，收藏用户仍能看到状态变化。
    if (java.util.Set.of("AVAILABLE", "RESERVED", "SOLD").contains(listing.status())) return true;
    if (subject == null) return false;
    PolicyState state = PolicyState.actor(c, subject.userId());
    AccessTarget target = AccessTarget.listing(listing);
    return allows(state, subject, Permission.LISTING_READ, target)
        || allows(state, subject, Permission.REVIEW_READ, target);
  }

  public static PolicyState personal(Connection c, AccessSubject subject) throws SQLException {
    PolicyState state = PolicyState.actor(c, subject.userId());
    var decision =
        ENGINE.decide(
            state,
            subject,
            Permission.PERSONAL,
            AccessTarget.user(campusloop.persistence.CatalogRepository.user(c, subject.userId())));
    if (!decision.allowed())
      throw new AccessDenied(decision, Permission.PERSONAL, AccessTarget.entryPoint());
    return state;
  }

  public static boolean allows(
      PolicyState state, AccessSubject subject, Permission permission, AccessTarget target) {
    return ENGINE.decide(state, subject, permission, target).allowed();
  }

  public void require(AccessSubject subject, Permission permission, AccessTarget target) {
    database.snapshot(
        c -> {
          require(c, subject, permission, target);
          return null;
        });
  }

  public Set<String> assigned(long actor) {
    return database.snapshot(
        c -> PolicyState.actor(c, actor).assignments().getOrDefault(actor, Set.of()));
  }

  public Map<String, Boolean> capabilities(AccessSubject subject) {
    return capabilities(subject, AccessTarget.entryPoint());
  }

  // 能力表用于界面展示，具体写入仍要在业务事务中复验。
  public Map<String, Boolean> capabilities(AccessSubject subject, AccessTarget target) {
    return database.snapshot(
        c -> {
          var state = PolicyState.actor(c, subject.userId());
          Map<String, Boolean> result = new LinkedHashMap<>();
          for (Permission permission : Permission.values())
            result.put(permission.code(), allows(state, subject, permission, target));
          return Map.copyOf(result);
        });
  }

  public Set<String> activate(AccessSubject subject, Set<String> roots) {
    return database.transaction(
        c -> {
          var state = PolicyState.actor(c, subject.userId());
          var user = state.users().get(subject.userId());
          if (user == null || !user.enabled()) throw new BusinessException(403, "当前账号已停用。");
          if (!state.assignments().getOrDefault(subject.userId(), Set.of()).containsAll(roots))
            throw new BusinessException(409, "角色分配已经变化，请刷新后重新选择。");
          for (String role : roots)
            if (!state.roles().get(role).enabled())
              throw new BusinessException(409, "所选角色已停用，请刷新后重新选择。");
          AuditStore.write(
              c,
              subject,
              "session:activate",
              AccessTarget.user(user),
              "SUCCESS",
              state.revision(),
              "更新本会话的激活角色",
              "直接激活角色：" + String.join("、", roots.stream().sorted().toList()),
              clock);
          return Set.copyOf(roots);
        });
  }

  public void denied(AccessSubject subject, AccessDenied denial) {
    database.transaction(
        c ->
            AuditStore.write(
                c,
                subject,
                denial.permission().code(),
                denial.target(),
                "DENIED",
                denial.decision().revision(),
                denial.getMessage(),
                String.join("\n", denial.decision().trace()),
                clock));
  }
}
