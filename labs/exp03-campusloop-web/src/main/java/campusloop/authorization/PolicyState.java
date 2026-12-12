package campusloop.authorization;

import campusloop.domain.UserAccount;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 事务内不可变策略视图；普通请求只装载当前账号的分配，治理预演装载全部账号。
public record PolicyState(
    long revision,
    Map<Long, UserAccount> users,
    Map<String, Role> roles,
    List<Grant> grants,
    Map<Long, Set<String>> assignments,
    Map<String, Set<String>> parents,
    Map<Long, Set<String>> campuses,
    List<Set<String>> mutexes) {
  public record Role(String code, String label, boolean enabled) {
    public String getCode() {
      return code;
    }

    public String getLabel() {
      return label;
    }

    public boolean isEnabled() {
      return enabled;
    }
  }

  public static PolicyState load(Connection connection) throws SQLException {
    return load(connection, null);
  }

  public static PolicyState actor(Connection connection, long user) throws SQLException {
    return load(connection, user);
  }

  private static PolicyState load(Connection connection, Long actor) throws SQLException {
    long revision;
    try (var statement =
            Sql.prepare(connection, "SELECT revision FROM auth_policy WHERE singleton=1");
        var rows = statement.executeQuery()) {
      if (!rows.next()) throw new SQLException("授权策略尚未初始化");
      revision = rows.getLong(1);
    }
    Map<Long, UserAccount> users = new LinkedHashMap<>();
    Object[] args = actor == null ? new Object[0] : new Object[] {actor};
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT id,username,display_name,avatar_color,campus,enabled,frozen,account_kind"
                    + " FROM app_user"
                    + (actor == null ? "" : " WHERE id=?")
                    + " ORDER BY id",
                args);
        var rows = statement.executeQuery()) {
      while (rows.next()) {
        long id = rows.getLong(1);
        users.put(
            id,
            new UserAccount(
                id,
                rows.getString(2),
                rows.getString(3),
                rows.getString(4),
                rows.getString(5),
                rows.getBoolean(6),
                rows.getBoolean(7),
                rows.getString(8)));
      }
    }
    Map<String, Role> roles = new LinkedHashMap<>();
    try (var statement =
            Sql.prepare(connection, "SELECT code,label,enabled FROM auth_role ORDER BY code");
        var rows = statement.executeQuery()) {
      while (rows.next()) {
        var role = new Role(rows.getString(1), rows.getString(2), rows.getBoolean(3));
        roles.put(role.code(), role);
      }
    }
    List<Grant> grants = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT role_code,permission_code,scope_kind,scope_ref FROM auth_grant ORDER BY"
                    + " role_code,permission_code,scope_kind,scope_ref");
        var rows = statement.executeQuery()) {
      while (rows.next())
        grants.add(
            new Grant(
                rows.getString(1),
                Permission.from(rows.getString(2)),
                rows.getString(3),
                rows.getString(4)));
    }
    Map<Long, Set<String>> assignments =
        userPairs(connection, "auth_user_role", "role_code", actor);
    Map<Long, Set<String>> campuses = userPairs(connection, "auth_managed_campus", "campus", actor);
    Map<String, Set<String>> parents = new HashMap<>();
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT child_code,parent_code FROM auth_role_edge ORDER BY"
                    + " child_code,parent_code");
        var rows = statement.executeQuery()) {
      while (rows.next())
        parents.computeIfAbsent(rows.getString(1), key -> new HashSet<>()).add(rows.getString(2));
    }
    List<Set<String>> mutexes = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT first_code,second_code FROM auth_role_mutex ORDER BY"
                    + " first_code,second_code");
        var rows = statement.executeQuery()) {
      while (rows.next()) mutexes.add(Set.of(rows.getString(1), rows.getString(2)));
    }
    return new PolicyState(
        revision,
        Map.copyOf(users),
        Map.copyOf(roles),
        List.copyOf(grants),
        immutable(assignments),
        immutable(parents),
        immutable(campuses),
        List.copyOf(mutexes));
  }

  private static Map<Long, Set<String>> userPairs(
      Connection connection, String table, String column, Long actor) throws SQLException {
    Map<Long, Set<String>> values = new HashMap<>();
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT user_id,"
                    + column
                    + " FROM "
                    + table
                    + (actor == null ? "" : " WHERE user_id=?"),
                actor == null ? new Object[0] : new Object[] {actor});
        var rows = statement.executeQuery()) {
      while (rows.next())
        values.computeIfAbsent(rows.getLong(1), key -> new HashSet<>()).add(rows.getString(2));
    }
    return values;
  }

  private static <K> Map<K, Set<String>> immutable(Map<K, Set<String>> values) {
    Map<K, Set<String>> result = new HashMap<>();
    values.forEach((key, value) -> result.put(key, Set.copyOf(value)));
    return Map.copyOf(result);
  }

  public Set<String> effective(AccessSubject subject) {
    Set<String> roots = new HashSet<>(assignments.getOrDefault(subject.userId(), Set.of()));
    if (!subject.allRoles()) roots.retainAll(subject.roots());
    Set<String> result = new HashSet<>();
    for (String root : roots) expand(root, result);
    return Set.copyOf(result);
  }

  private void expand(String code, Set<String> result) {
    Role role = roles.get(code);
    if (role == null || !role.enabled() || !result.add(code)) return;
    for (String parent : parents.getOrDefault(code, Set.of())) expand(parent, result);
  }

  public List<Grant> matching(AccessSubject subject, Permission permission) {
    Set<String> effective = effective(subject);
    return grants.stream()
        .filter(grant -> effective.contains(grant.role()) && grant.permission() == permission)
        .toList();
  }
}
