package campusloop.authorization;

import campusloop.application.BusinessException;
import campusloop.application.Passwords;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// 预演在保存点内执行真实命令并回滚；提交在排他门控内重新鉴权、验版本和校验约束。
public final class GovernanceService {
  public static final long MAX_COMPARISONS = 250_000;
  public static final int MAX_OPEN_PREVIEWS = 64;
  private final Database database;
  private final Clock clock;
  private final long comparisonLimit;
  private final Map<String, PermissionPreview> previews = new ConcurrentHashMap<>();
  private final PolicyValidator validator = new PolicyValidator();

  public GovernanceService(Database database, Clock clock) {
    this(database, clock, MAX_COMPARISONS);
  }

  // 资源较小的部署可降低完整比较预算；默认上限与实验二保持一致。
  public GovernanceService(Database database, Clock clock, long comparisonLimit) {
    if (comparisonLimit < 1 || comparisonLimit > MAX_COMPARISONS)
      throw new IllegalArgumentException("比较预算须在1—250000之间");
    this.database = database;
    this.clock = clock;
    this.comparisonLimit = comparisonLimit;
  }

  // 在保存点内执行真实变更并比较授权差异，随后回滚业务变更，仅保留预演证据。
  public PermissionPreview preview(
      AccessSubject subject, String session, PolicyChange change, long expectedRevision) {
    removeExpired();
    PermissionPreview result =
        governed(
            subject,
            change.summary(),
            c -> {
              AccessControl.require(c, subject, Permission.IAM, AccessTarget.system());
              PolicyState before = PolicyState.load(c);
              if (before.revision() != expectedRevision)
                throw new BusinessException(409, "策略已在另一页面更新，请刷新后重新预演。");
              if (change instanceof PolicyChange.AccountState account)
                AccessControl.require(
                    c,
                    subject,
                    Permission.ACCOUNT,
                    AccessTarget.user(
                        campusloop.persistence.CatalogRepository.user(c, account.userId())));
              Map<Long, String> listingStates = listingStates(c);
              // 保存点隔离临时的策略和商品联动变化；预演结束后仍可在外层事务保存审计。
              var savepoint = c.setSavepoint();
              List<PermissionPreview.Impact> impacts;
              long comparisons, changedListings;
              String afterEvidence;
              try {
                change.apply(c, subject, clock);
                PolicyState after = PolicyState.load(c);
                validator.validate(after);
                Set<String> affectedKinds = new java.util.HashSet<>();
                for (long user : before.users().keySet())
                  for (Permission permission : Permission.values())
                    if (mayChange(before, after, user, permission)
                        && permission != Permission.LISTING_PUBLISH
                        && permission != Permission.ORDER_CREATE)
                      affectedKinds.add(permission.kind());
                List<NamedTarget> targets = targets(c, affectedKinds);
                List<PermissionPreview.Impact> differences = new ArrayList<>();
                long checked = 0;
                var engine = new AuthorizationEngine();
                for (var user :
                    before.users().values().stream()
                        .sorted(
                            java.util.Comparator.comparingLong(campusloop.domain.UserAccount::id))
                        .toList()) {
                  AccessSubject baseline = AccessSubject.assigned(user.id());
                  for (Permission permission : Permission.values()) {
                    if (!mayChange(before, after, user.id(), permission)) continue;
                    if (++checked > comparisonLimit) throw tooLarge();
                    compare(
                        engine,
                        before,
                        after,
                        baseline,
                        permission,
                        AccessTarget.entryPoint(),
                        "操作入口",
                        differences);
                    if (permission == Permission.LISTING_PUBLISH
                        || permission == Permission.ORDER_CREATE) continue;
                    for (NamedTarget target : targets)
                      if (permission.kind().equals(target.target().kind())) {
                        if (++checked > comparisonLimit) throw tooLarge();
                        compare(
                            engine,
                            before,
                            after,
                            baseline,
                            permission,
                            target.target(),
                            target.label(),
                            differences);
                      }
                  }
                }
                impacts = List.copyOf(differences);
                comparisons = checked;
                changedListings =
                    listingStates(c).entrySet().stream()
                        .filter(
                            entry -> !entry.getValue().equals(listingStates.get(entry.getKey())))
                        .count();
                afterEvidence = PolicyEvidence.describe(after);
              } finally {
                c.rollback(savepoint);
                c.releaseSavepoint(savepoint);
              }
              var preview =
                  new PermissionPreview(
                      UUID.randomUUID().toString(),
                      Passwords.digest(session),
                      subject,
                      before.revision(),
                      clock.instant().plus(Duration.ofMinutes(5)),
                      change,
                      PolicyEvidence.describe(before),
                      afterEvidence,
                      impacts,
                      comparisons,
                      changedListings);
              AuditStore.write(
                  c,
                  subject,
                  "policy:preview",
                  AccessTarget.system(),
                  "PREVIEW",
                  before.revision(),
                  change.summary(),
                  "预演完成，业务和策略修改已回滚至保存点。\n比较数="
                      + comparisons
                      + "；变化数="
                      + impacts.size()
                      + "\n变更前\n"
                      + preview.beforeEvidence
                      + "\n变更后\n"
                      + afterEvidence
                      + "\n"
                      + preview.impactEvidence(),
                  clock);
              return preview;
            });
    // 每个账号保留最近四份预演，生命周期清理与容量上限共同约束内存。
    synchronized (previews) {
      removeExpired();
      var owned =
          previews.values().stream()
              .filter(value -> value.owner == subject.userId())
              .sorted(java.util.Comparator.comparing(value -> value.expiresAt))
              .toList();
      for (int index = 0; index <= owned.size() - 4; index++)
        previews.remove(owned.get(index).token);
      if (previews.size() >= MAX_OPEN_PREVIEWS)
        throw new BusinessException(503, "待确认预演已达容量上限，请完成或关闭已有预演后重试。");
      previews.put(result.token, result);
    }
    return result;
  }

  public PermissionPreview get(AccessSubject subject, String session, String token) {
    return database.snapshot(
        c -> {
          AccessControl.require(c, subject, Permission.IAM, AccessTarget.system());
          return lookup(subject, session, token);
        });
  }

  // 预演令牌绑定操作者、会话、激活角色与有效期，跨会话或切换角色后重新预演。
  // 预演凭据与操作者、会话和有效期绑定，便于确认时定位原计划。
  private PermissionPreview lookup(AccessSubject subject, String session, String token) {
    PermissionPreview preview = previews.get(token);
    if (preview == null
        || preview.owner != subject.userId()
        || !preview.sessionDigest.equals(Passwords.digest(session))
        || preview.allRoles != subject.allRoles()
        || !preview.roots.equals(subject.roots())
        || !clock.instant().isBefore(preview.expiresAt))
      throw new BusinessException(409, "预演已失效，请按当前会话和角色重新预演。");
    return preview;
  }

  // 正式提交重新核对策略版本及约束；同一预演重复确认返回已经提交的版本号。
  private long commitOnce(AccessSubject subject, String session, String token) {
    PermissionPreview preview = get(subject, session, token);
    synchronized (preview) {
      return governed(
          subject,
          preview.change.summary(),
          c -> {
            AccessControl.require(c, subject, Permission.IAM, AccessTarget.system());
            lookup(subject, session, token);
            if (preview.committedRevision != null) return preview.committedRevision;
            PolicyState before = PolicyState.load(c);
            // 预演基于旧策略时，先让操作者重新核对实际会受影响的对象。
            if (before.revision() != preview.revision)
              throw new BusinessException(409, "策略已变化，请重新预演后提交。");
            if (preview.change instanceof PolicyChange.AccountState account)
              AccessControl.require(
                  c,
                  subject,
                  Permission.ACCOUNT,
                  AccessTarget.user(
                      campusloop.persistence.CatalogRepository.user(c, account.userId())));
            preview.change.apply(c, subject, clock);
            PolicyState after = PolicyState.load(c);
            validator.validate(after);
            // 版本推进和审计沿用当前事务，确保记录里的版本确实对应这次变更。
            Sql.update(c, "UPDATE auth_policy SET revision=revision+1 WHERE singleton=1");
            long revision = before.revision() + 1;
            AuditStore.write(
                c,
                subject,
                "policy:commit",
                AccessTarget.system(),
                "SUCCESS",
                revision,
                preview.change.summary(),
                "预演基线 v"
                    + preview.revision
                    + "；受影响账号="
                    + preview.getAffectedUsers()
                    + "\n变更前\n"
                    + PolicyEvidence.describe(before)
                    + "\n变更后\n"
                    + PolicyEvidence.describe(after)
                    + "\n"
                    + preview.impactEvidence(),
                clock);
            return revision;
          });
    }
  }

  // 只有数据库确认成功后，才在前台把令牌标记为已提交。
  public long submit(AccessSubject subject, String session, String token) {
    PermissionPreview preview = get(subject, session, token);
    synchronized (preview) {
      long revision = commitOnce(subject, session, token);
      preview.committedRevision = revision;
      return revision;
    }
  }

  // 备忘录保存角色配置的完整内部状态；恢复仍经过变更预演及正式提交约束。
  public long snapshot(AccessSubject subject, String role, String label) {
    return database.transaction(
        c -> {
          var decision = AccessControl.require(c, subject, Permission.IAM, AccessTarget.system());
          long id = RoleMemento.capture(c, subject, role, label, clock);
          AuditStore.write(
              c,
              subject,
              "policy:snapshot",
              AccessTarget.system(),
              "SUCCESS",
              decision.revision(),
              "保存角色快照：" + label,
              "快照 #" + id + "；角色 " + role,
              clock);
          return id;
        });
  }

  public PermissionPreview restorePreview(
      AccessSubject subject, String session, long snapshot, long revision) {
    PolicyChange.RolePolicy change =
        database.snapshot(
            c -> {
              AccessControl.require(c, subject, Permission.IAM, AccessTarget.system());
              return RoleMemento.restore(c, snapshot);
            });
    return preview(subject, session, change, revision);
  }

  public void discardSession(String session) {
    String digest = Passwords.digest(session);
    previews.values().removeIf(preview -> preview.sessionDigest.equals(digest));
  }

  private void removeExpired() {
    previews.values().removeIf(preview -> !clock.instant().isBefore(preview.expiresAt));
  }

  private BusinessException tooLarge() {
    return new BusinessException(422, "本次预演超过" + comparisonLimit + "个完整比较，请拆分角色或授权后分步调整。");
  }

  private static void compare(
      AuthorizationEngine engine,
      PolicyState before,
      PolicyState after,
      AccessSubject subject,
      Permission permission,
      AccessTarget target,
      String label,
      List<PermissionPreview.Impact> differences) {
    boolean first = engine.decide(before, subject, permission, target).allowed(),
        second = engine.decide(after, subject, permission, target).allowed();
    if (first != second)
      differences.add(
          new PermissionPreview.Impact(
              subject.userId(),
              before.users().get(subject.userId()).name(),
              permission.code(),
              permission.getLabel(),
              label,
              first,
              second));
  }

  private record NamedTarget(AccessTarget target, String label) {}

  // 从数据库提取受策略变动影响的目标，供预演逐一比较旧规则与新规则。
  private static List<NamedTarget> targets(Connection c, Set<String> kinds) throws SQLException {
    List<NamedTarget> result = new ArrayList<>();
    if (kinds.contains("SYSTEM")) result.add(new NamedTarget(AccessTarget.system(), "系统治理"));
    if (kinds.contains("USER"))
      for (var user : PolicyState.load(c).users().values())
        result.add(
            new NamedTarget(AccessTarget.user(user), "账号 #" + user.id() + " · " + user.name()));
    if (kinds.contains("LISTING"))
      try (var statement =
              Sql.prepare(
                  c, "SELECT id,seller_id,campus,title FROM listing ORDER BY id LIMIT 250001");
          var rows = statement.executeQuery()) {
        while (rows.next()) {
          long id = rows.getLong(1);
          result.add(
              new NamedTarget(
                  new AccessTarget("LISTING", id, rows.getLong(2), 0, rows.getString(3), id, false),
                  "商品 #" + id + " · " + rows.getString(4)));
        }
      }
    if (kinds.contains("ORDER"))
      try (var statement =
              Sql.prepare(
                  c,
                  "SELECT id,buyer_id,seller_id,snapshot_campus,listing_id FROM trade_order ORDER"
                      + " BY id LIMIT 250001");
          var rows = statement.executeQuery()) {
        while (rows.next())
          result.add(
              new NamedTarget(
                  new AccessTarget(
                      "ORDER",
                      rows.getLong(1),
                      rows.getLong(2),
                      rows.getLong(3),
                      rows.getString(4),
                      rows.getLong(5),
                      false),
                  "订单 CL-%06d".formatted(rows.getLong(1))));
      }
    if (kinds.contains("AUDIT"))
      try (var statement =
              Sql.prepare(
                  c, "SELECT id,actor_id,campus,item_id FROM auth_audit ORDER BY id LIMIT 250001");
          var rows = statement.executeQuery()) {
        while (rows.next())
          result.add(
              new NamedTarget(
                  new AccessTarget(
                      "AUDIT",
                      rows.getLong(1),
                      rows.getLong(2),
                      0,
                      rows.getString(3),
                      rows.getLong(4),
                      false),
                  "审计 #" + rows.getLong(1)));
      }
    return List.copyOf(result);
  }

  // 相同有效范围与账号条件产生相同允许结果，跳过等价组合后仍完整比较受影响目标。
  private static boolean mayChange(
      PolicyState before, PolicyState after, long user, Permission permission) {
    var first = before.users().get(user);
    var second = after.users().get(user);
    if (first.enabled() != second.enabled()) return true;
    if ((permission == Permission.LISTING_PUBLISH || permission == Permission.ORDER_CREATE)
        && first.frozen() != second.frozen()) return true;
    AccessSubject subject = AccessSubject.assigned(user);
    Set<String> firstGrants = new java.util.HashSet<>(), secondGrants = new java.util.HashSet<>();
    for (Grant grant : before.matching(subject, permission))
      firstGrants.add(grant.scope() + ":" + grant.reference());
    for (Grant grant : after.matching(subject, permission))
      secondGrants.add(grant.scope() + ":" + grant.reference());
    if (!firstGrants.equals(secondGrants)) return true;
    return firstGrants.contains("CAMPUS:")
        && !before
            .campuses()
            .getOrDefault(user, Set.of())
            .equals(after.campuses().getOrDefault(user, Set.of()));
  }

  private <T> T governed(AccessSubject subject, String summary, Database.Work<T> work) {
    try {
      return database.governance(work);
    } catch (BusinessException rejected) {
      if (!(rejected instanceof AccessDenied)) {
        try {
          database.transaction(
              c ->
                  AuditStore.write(
                      c,
                      subject,
                      "policy:reject",
                      AccessTarget.system(),
                      "REJECTED",
                      PolicyState.actor(c, subject.userId()).revision(),
                      "治理变更已拒绝：" + rejected.getMessage(),
                      summary,
                      clock));
        } catch (RuntimeException auditFailure) {
          rejected.addSuppressed(auditFailure);
          System.getLogger(getClass().getName())
              .log(System.Logger.Level.WARNING, "治理拒绝审计写入失败", auditFailure);
        }
      }
      throw rejected;
    }
  }

  private static Map<Long, String> listingStates(Connection c) throws SQLException {
    Map<Long, String> result = new HashMap<>();
    try (var statement = Sql.prepare(c, "SELECT id,status FROM listing");
        var rows = statement.executeQuery()) {
      while (rows.next()) result.put(rows.getLong(1), rows.getString(2));
    }
    return Map.copyOf(result);
  }
}
