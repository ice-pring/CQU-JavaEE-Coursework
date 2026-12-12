package labgate.auth;

import java.sql.*;
import java.util.*;
import labgate.db.*;
import labgate.domain.*;

/** 在同一事务中加载策略快照，供授权判定、过滤和预演复用。 */
public record PolicyState(
    long version,
    Map<String, User> users,
    Map<String, Role> roles,
    Map<String, Permission> permissions,
    List<Grant> grants,
    Map<String, Set<String>> assignments,
    Map<String, Set<String>> children,
    Map<String, Set<String>> managedLabs,
    List<List<String>> conflicts) {
  public static PolicyState load(Connection c) throws SQLException {
    Map<String, User> users = new LinkedHashMap<>();
    for (User u :
        Sql.list(
            c,
            "SELECT * FROM app_user ORDER BY id",
            r ->
                new User(
                    r.getString("id"),
                    r.getString("username"),
                    r.getString("display_name"),
                    r.getString("lab_id"),
                    r.getBoolean("enabled")))) users.put(u.id(), u);
    Map<String, Role> roles = new LinkedHashMap<>();
    for (Role r :
        Sql.list(
            c,
            "SELECT * FROM app_role ORDER BY id",
            x ->
                new Role(
                    x.getString("id"),
                    x.getString("name"),
                    x.getBoolean("enabled"),
                    x.getBoolean("built_in")))) roles.put(r.id(), r);
    Map<String, Permission> permissions = new LinkedHashMap<>();
    for (Permission p :
        Sql.list(
            c,
            "SELECT * FROM permission_def ORDER BY code",
            r ->
                new Permission(
                    r.getString("code"),
                    r.getString("label"),
                    r.getString("kind"),
                    r.getString("target_kind"),
                    r.getBoolean("built_in")))) permissions.put(p.code(), p);
    List<Grant> grants =
        Sql.list(
            c,
            "SELECT * FROM role_grant ORDER BY role_id,permission_code,scope,asset_id",
            r ->
                new Grant(
                    r.getString(1), r.getString(2), Scope.valueOf(r.getString(3)), r.getString(4)));
    return new PolicyState(
        Database.version(c),
        Map.copyOf(users),
        Map.copyOf(roles),
        Map.copyOf(permissions),
        grants,
        pairs(c, "SELECT user_id,role_id FROM user_role"),
        pairs(c, "SELECT senior,junior FROM role_edge"),
        pairs(c, "SELECT user_id,lab_id FROM lab_manager"),
        Sql.list(
            c,
            "SELECT first_role,second_role FROM role_conflict",
            r -> List.of(r.getString(1), r.getString(2))));
  }

  private static Map<String, Set<String>> pairs(Connection c, String query) throws SQLException {
    Map<String, Set<String>> map = new HashMap<>();
    for (List<String> p : Sql.list(c, query, r -> List.of(r.getString(1), r.getString(2))))
      map.computeIfAbsent(p.get(0), k -> new HashSet<>()).add(p.get(1));
    Map<String, Set<String>> out = new HashMap<>();
    map.forEach((k, v) -> out.put(k, Set.copyOf(v)));
    return Map.copyOf(out);
  }

  public Set<String> effectiveRoles(Session session) {
    Set<String> assigned = assignments.getOrDefault(session.userId(), Set.of());
    Set<String> roots = new HashSet<>(assigned);
    if (!session.allRoles()) roots.retainAll(session.activeRoles());
    Set<String> result = new HashSet<>();
    for (String id : roots) expand(id, result);
    return Set.copyOf(result);
  }
  /** 沿启用角色展开继承闭包，结果集同时用于去除重复继承路径。 */
  private void expand(String id, Set<String> out) {
    Role role = roles.get(id);
    if (role == null || !role.enabled() || !out.add(id)) return;
    for (String next : children.getOrDefault(id, Set.of())) expand(next, out);
  }

  public List<Grant> matching(Session session, String permission) {
    Set<String> ids = effectiveRoles(session);
    return grants.stream()
        .filter(g -> g.permission().equals(permission) && ids.contains(g.roleId()))
        .toList();
  }

  public Set<String> roleClosure(String role) {
    Set<String> result = new HashSet<>();
    expand(role, result);
    return Set.copyOf(result);
  }
}
