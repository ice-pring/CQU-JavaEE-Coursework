package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.authorization.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 治理与审计读模型；审计列表、计数和详情共用同一权限范围。
public final class GovernanceRepository {
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");
  private final Database database;

  public GovernanceRepository(Database database) {
    this.database = database;
  }

  public Map<String, Object> mine(AccessSubject subject, String permission) {
    return database.snapshot(
        c -> {
          PolicyState state = PolicyState.actor(c, subject.userId());
          var user = state.users().get(subject.userId());
          if (user == null || !user.enabled()) throw new BusinessException(403, "当前账号已停用。");
          Set<String> direct = state.assignments().getOrDefault(subject.userId(), Set.of()),
              effective = state.effective(subject);
          List<Map<String, Object>> roles = new ArrayList<>();
          for (String code : direct.stream().sorted().toList()) {
            var role = state.roles().get(code);
            roles.add(
                Map.of(
                    "code",
                    code,
                    "label",
                    role.label(),
                    "enabled",
                    role.enabled(),
                    "active",
                    subject.allRoles() || subject.roots().contains(code)));
          }
          List<Grant> grants =
              state.grants().stream().filter(grant -> effective.contains(grant.role())).toList();
          List<Map<String, Object>> permissions = new ArrayList<>();
          var engine = new AuthorizationEngine();
          for (Permission value : Permission.values()) {
            var decision = engine.decide(state, subject, value, AccessTarget.entryPoint());
            permissions.add(
                Map.of(
                    "label",
                    value.getLabel(),
                    "code",
                    value.code(),
                    "allowed",
                    decision.allowed(),
                    "reason",
                    decision.reason()));
          }
          Permission selected =
              permission.isBlank() ? Permission.ORDER_READ : Permission.from(permission);
          var decision = engine.decide(state, subject, selected, AccessTarget.entryPoint());
          return Map.of(
              "revision",
              state.revision(),
              "roles",
              List.copyOf(roles),
              "effectiveRoles",
              effective.stream().sorted().map(state.roles()::get).toList(),
              "grants",
              grants,
              "permissions",
              permissions,
              "campuses",
              state.campuses().getOrDefault(subject.userId(), Set.of()).stream().sorted().toList(),
              "selected",
              selected,
              "trace",
              decision.trace(),
              "allowed",
              decision.allowed());
        });
  }

  // 治理界面读取同一版本下的角色、成员与授权明细，供预演提交引用。
  public Map<String, Object> overview(
      AccessSubject subject, String roleCode, long userId, int page) {
    MemberRepository.page(page);
    return database.snapshot(
        c -> {
          AccessControl.require(c, subject, Permission.IAM, AccessTarget.system());
          PolicyState state = PolicyState.load(c);
          String selected = roleCode.isBlank() ? "REVIEWER" : roleCode;
          boolean creating = "new".equals(selected);
          if (!creating && !state.roles().containsKey(selected))
            throw new BusinessException(404, "这个角色暂时找不到了。");
          Map<String, Object> result = new LinkedHashMap<>();
          result.put("revision", state.revision());
          result.put(
              "roles",
              state.roles().values().stream()
                  .filter(r -> Set.of("MEMBER", "REVIEWER", "ADMIN").contains(r.code()))
                  .sorted(Comparator.comparing(PolicyState.Role::code))
                  .toList());
          result.put("roleCount", 3);
          result.put("userCount", state.users().size());
          result.put("grantCount", state.grants().size());
          var role = creating ? new PolicyState.Role("", "", true) : state.roles().get(selected);
          result.put("selectedRole", role);
          result.put("creating", creating);
          result.put("parents", state.parents().getOrDefault(selected, Set.of()));
          Set<String> mutexes = new java.util.HashSet<>();
          for (var pair : state.mutexes())
            if (pair.contains(selected))
              for (String other : pair) if (!other.equals(selected)) mutexes.add(other);
          result.put("mutexes", Set.copyOf(mutexes));
          result.put(
              "grants",
              state.grants().stream().filter(grant -> grant.role().equals(selected)).toList());
          List<Map<String, Object>> users = new ArrayList<>();
          var ordered =
              state.users().values().stream()
                  .sorted(Comparator.comparingLong(campusloop.domain.UserAccount::id))
                  .toList();
          int pages = Math.max(1, (ordered.size() + 19) / 20), current = Math.min(page, pages);
          for (var user :
              ordered.subList((current - 1) * 20, Math.min(current * 20, ordered.size())))
            users.add(
                Map.of(
                    "account",
                    user,
                    "roles",
                    state.assignments().getOrDefault(user.id(), Set.of()).stream()
                        .sorted()
                        .toList(),
                    "campuses",
                    state.campuses().getOrDefault(user.id(), Set.of()).stream().sorted().toList()));
          result.put("users", List.copyOf(users));
          result.put("page", current);
          result.put("pages", pages);
          if (userId > 0) {
            var user = state.users().get(userId);
            if (user == null) throw new BusinessException(404, "这个账号暂时找不到了。");
            result.put("selectedUser", user);
            result.put("userRoles", state.assignments().getOrDefault(userId, Set.of()));
            result.put("userCampuses", state.campuses().getOrDefault(userId, Set.of()));
            result.put(
                "canManageSelected",
                AccessControl.allows(state, subject, Permission.ACCOUNT, AccessTarget.user(user)));
          }
          List<Map<String, Object>> snapshots = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT s.*,u.display_name FROM auth_snapshot s JOIN app_user u ON"
                          + " s.actor_id=u.id WHERE role_code=? ORDER BY s.id DESC LIMIT 10",
                      selected);
              var rows = statement.executeQuery()) {
            while (rows.next())
              snapshots.add(
                  Map.of(
                      "id",
                      rows.getLong("id"),
                      "label",
                      rows.getString("label"),
                      "actor",
                      rows.getString("display_name"),
                      "revision",
                      rows.getLong("policy_revision"),
                      "time",
                      rows.getObject("created_at", LocalDateTime.class).format(TIME)));
          }
          result.put("snapshots", List.copyOf(snapshots));
          return result;
        });
  }

  // 查询审计前先限制角色可读范围，再应用结果和关键词过滤。
  public Map<String, Object> audit(
      AccessSubject subject, String query, String result, int page, Long id) {
    MemberRepository.page(page);
    ReadSelection.validateAudit(query, result);
    return database.snapshot(
        c -> {
          var scope =
              AccessControl.scope(
                  c,
                  subject,
                  Permission.AUDIT,
                  new ScopePolicies.Columns("a.actor_id", null, "a.campus", "a.item_id"));
          var selected = ReadSelection.audit(scope, query, result, id);
          String where = selected.where();
          List<Object> arguments = new ArrayList<>(selected.arguments());
          long total;
          try (var statement =
                  Sql.prepare(c, "SELECT COUNT(*) FROM auth_audit a" + where, arguments.toArray());
              var rows = statement.executeQuery()) {
            rows.next();
            total = rows.getLong(1);
          }
          if (id != null && total == 0) throw new BusinessException(404, "这条审计记录暂时找不到了。");
          long pages = Math.max(1, (total + 19) / 20);
          int current = (int) Math.min(page, pages);
          arguments.add(20);
          arguments.add((current - 1) * 20);
          List<Map<String, Object>> entries = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT a.*,COALESCE(u.display_name,'系统维护') display_name FROM auth_audit a"
                          + " LEFT JOIN app_user u ON a.actor_id=u.id"
                          + where
                          + " ORDER BY a.created_at DESC,a.id DESC LIMIT ? OFFSET ?",
                      arguments.toArray());
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              Map<String, Object> row = new LinkedHashMap<>();
              row.put("id", rows.getLong("id"));
              row.put("actor", rows.getString("display_name"));
              row.put("action", rows.getString("action"));
              row.put("summary", rows.getString("summary"));
              row.put("result", rows.getString("result"));
              row.put("revision", rows.getLong("policy_revision"));
              row.put("request", rows.getString("request_id"));
              row.put("target", rows.getString("target_kind") + " #" + rows.getLong("target_id"));
              row.put("time", rows.getObject("created_at", LocalDateTime.class).format(TIME));
              if (id != null) row.put("evidence", rows.getString("evidence"));
              entries.add(row);
            }
          }
          return Map.of(
              "items",
              List.copyOf(entries),
              "total",
              total,
              "page",
              current,
              "pages",
              pages,
              "revision",
              PolicyState.actor(c, subject.userId()).revision());
        });
  }
}
