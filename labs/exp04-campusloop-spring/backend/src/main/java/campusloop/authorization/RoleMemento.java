package campusloop.authorization;

import campusloop.application.BusinessException;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

// 持久化角色策略快照；恢复转换成普通变更命令，继续执行当前约束与影响预演。
public final class RoleMemento {
  private RoleMemento() {}

  public static long capture(
      Connection c, AccessSubject subject, String role, String label, Clock clock)
      throws SQLException {
    var state = PolicyState.load(c);
    var current = state.roles().get(role);
    if (current == null) throw new BusinessException(404, "这个角色暂时找不到了。");
    if (label == null || label.isBlank() || label.strip().length() > 80)
      throw new BusinessException(422, "快照名称请填写1—80个字。");
    long id =
        Sql.insert(
            c,
            "INSERT INTO"
                + " auth_snapshot(role_code,role_label,role_enabled,actor_id,label,policy_revision,created_at)"
                + " VALUES(?,?,?,?,?,?,?)",
            role,
            current.label(),
            current.enabled(),
            subject.userId(),
            label.strip(),
            state.revision(),
            LocalDateTime.now(clock));
    for (Grant grant : state.grants())
      if (grant.role().equals(role))
        Sql.update(
            c,
            "INSERT INTO auth_snapshot_grant VALUES(?,?,?,?)",
            id,
            grant.permission().code(),
            grant.scope(),
            grant.reference());
    for (String parent : state.parents().getOrDefault(role, java.util.Set.of()))
      Sql.update(c, "INSERT INTO auth_snapshot_relation VALUES(?,'PARENT',?)", id, parent);
    for (var pair : state.mutexes())
      if (pair.contains(role))
        for (String other : pair)
          if (!other.equals(role))
            Sql.update(c, "INSERT INTO auth_snapshot_relation VALUES(?,'MUTEX',?)", id, other);
    return id;
  }

  public static PolicyChange.RolePolicy restore(Connection c, long snapshot) throws SQLException {
    String role, label;
    boolean enabled;
    try (var statement =
            Sql.prepare(
                c,
                "SELECT role_code,role_label,role_enabled FROM auth_snapshot WHERE id=?",
                snapshot);
        var rows = statement.executeQuery()) {
      if (!rows.next()) throw new BusinessException(404, "这份角色快照暂时找不到了。");
      role = rows.getString(1);
      label = rows.getString(2);
      enabled = rows.getBoolean(3);
    }
    var parents = new HashSet<String>();
    var mutexes = new HashSet<String>();
    List<Grant> grants = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                c,
                "SELECT permission_code,scope_kind,scope_ref FROM auth_snapshot_grant WHERE"
                    + " snapshot_id=? ORDER BY permission_code,scope_kind,scope_ref",
                snapshot);
        var rows = statement.executeQuery()) {
      while (rows.next())
        grants.add(
            new Grant(
                role, Permission.from(rows.getString(1)), rows.getString(2), rows.getString(3)));
    }
    try (var statement =
            Sql.prepare(
                c,
                "SELECT relation_kind,role_code FROM auth_snapshot_relation WHERE snapshot_id=?",
                snapshot);
        var rows = statement.executeQuery()) {
      while (rows.next())
        ("PARENT".equals(rows.getString(1)) ? parents : mutexes).add(rows.getString(2));
    }
    return new PolicyChange.RolePolicy(role, label, enabled, parents, mutexes, grants);
  }
}
