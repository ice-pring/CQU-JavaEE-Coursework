package campusloop.authorization;

import campusloop.application.BusinessException;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

// 预演与提交执行同一个不可变变更命令，避免两套修改逻辑产生差异。
public sealed interface PolicyChange
    permits PolicyChange.RolePolicy, PolicyChange.Membership, PolicyChange.AccountState {
  void apply(Connection connection, AccessSubject subject, Clock clock) throws SQLException;

  String summary();

  record RolePolicy(
      String role,
      String label,
      boolean enabled,
      Set<String> parents,
      Set<String> mutexes,
      List<Grant> grants)
      implements PolicyChange {
    public RolePolicy {
      label = label == null ? "" : label.strip();
      parents = Set.copyOf(parents);
      mutexes = Set.copyOf(mutexes);
      grants = List.copyOf(grants);
      if (role == null || !role.matches("[A-Z][A-Z0-9_]{1,31}"))
        throw new BusinessException(422, "角色编码使用2—32位大写字母、数字和下划线，并以字母开头。");
      if (label.isEmpty() || label.length() > 48)
        throw new BusinessException(422, "角色名称请填写1—48个字。");
      if (parents.contains(role) || mutexes.contains(role))
        throw new BusinessException(422, "父角色与互斥角色须选择其他角色。");
      if (grants.size() > 128 || grants.stream().distinct().count() != grants.size())
        throw new BusinessException(422, "授权最多128条，同一授权请保留一条。");
      if (grants.stream().anyMatch(grant -> !grant.role().equals(role)))
        throw new BusinessException(422, "授权记录与目标角色不一致。");
    }

    @Override
    public void apply(Connection c, AccessSubject subject, Clock clock) throws SQLException {
      PolicyState current = PolicyState.load(c);
      if (!current.roles().keySet().containsAll(parents)
          || !current.roles().keySet().containsAll(mutexes))
        throw new BusinessException(422, "所选角色已变化，请刷新后重新选择。");
      if (current.roles().containsKey(role))
        Sql.update(c, "UPDATE auth_role SET label=?,enabled=? WHERE code=?", label, enabled, role);
      else {
        if (current.roles().size() >= 64) throw new BusinessException(422, "角色已达64个，请先整理现有角色。");
        Sql.update(
            c, "INSERT INTO auth_role(code,label,enabled) VALUES(?,?,?)", role, label, enabled);
      }
      Sql.update(c, "DELETE FROM auth_role_edge WHERE child_code=?", role);
      for (String parent : parents.stream().sorted().toList())
        Sql.update(c, "INSERT INTO auth_role_edge VALUES(?,?)", role, parent);
      Sql.update(c, "DELETE FROM auth_role_mutex WHERE first_code=? OR second_code=?", role, role);
      for (String other : mutexes.stream().sorted().toList())
        Sql.update(
            c,
            "INSERT INTO auth_role_mutex VALUES(?,?)",
            role.compareTo(other) < 0 ? role : other,
            role.compareTo(other) < 0 ? other : role);
      Sql.update(c, "DELETE FROM auth_grant WHERE role_code=?", role);
      for (Grant grant : grants) {
        if ("ITEM".equals(grant.scope()))
          CatalogRepository.get(c, Long.parseLong(grant.reference()), false);
        Sql.update(
            c,
            "INSERT INTO auth_grant VALUES(?,?,?,?)",
            role,
            grant.permission().code(),
            grant.scope(),
            grant.reference());
      }
    }

    @Override
    public String summary() {
      return "更新角色“" + label + "”的状态、继承和授权";
    }
  }

  record Membership(long userId, Set<String> roles, Set<String> campuses) implements PolicyChange {
    public Membership {
      roles = Set.copyOf(roles);
      campuses = Set.copyOf(campuses);
      if (!Set.of("虎溪校区", "沙坪坝校区").containsAll(campuses))
        throw new BusinessException(422, "请选择有效的被管理校区。");
    }

    @Override
    public void apply(Connection c, AccessSubject subject, Clock clock) throws SQLException {
      var account = CatalogRepository.user(c, userId);
      for (String role : Set.of("MEMBER", "REVIEWER", "ADMIN"))
        if (roles.contains(role) && !account.kind().equals(role))
          throw new BusinessException(422, "账号用途与所选身份不一致，请为工作身份创建专用账号。");
      if (!PolicyState.load(c).roles().keySet().containsAll(roles))
        throw new BusinessException(422, "所选角色已变化，请刷新后重新选择。");
      Sql.update(c, "DELETE FROM auth_user_role WHERE user_id=?", userId);
      for (String role : roles.stream().sorted().toList())
        Sql.update(c, "INSERT INTO auth_user_role VALUES(?,?)", userId, role);
      Sql.update(c, "DELETE FROM auth_managed_campus WHERE user_id=?", userId);
      for (String campus : campuses.stream().sorted().toList())
        Sql.update(c, "INSERT INTO auth_managed_campus VALUES(?,?)", userId, campus);
    }

    @Override
    public String summary() {
      return "调整账号 #" + userId + "的角色与管理校区";
    }
  }

  record AccountState(long userId, String operation, String reason) implements PolicyChange {
    public AccountState {
      reason = reason == null ? "" : reason.strip();
      if (operation == null
          || !Set.of("freeze", "unfreeze", "disable", "enable").contains(operation))
        throw new BusinessException(422, "请选择有效的账户操作。");
      if (reason.isEmpty() || reason.length() > 300)
        throw new BusinessException(422, "请填写1—300字的处理原因。");
    }

    @Override
    public void apply(Connection c, AccessSubject subject, Clock clock) throws SQLException {
      var user = CatalogRepository.user(c, userId);
      if ("disable".equals(operation)) {
        try (var statement =
                Sql.prepare(
                    c,
                    "SELECT COUNT(*) FROM trade_order WHERE (buyer_id=? OR seller_id=?) AND status"
                        + " NOT IN ('COMPLETED','CANCELLED','EXPIRED')",
                    userId,
                    userId);
            var rows = statement.executeQuery()) {
          rows.next();
          if (rows.getLong(1) > 0) throw new BusinessException(409, "该账号存在未结交易，请先冻结新增交易并处理交接。");
        }
      }
      boolean enabled =
          switch (operation) {
            case "disable" -> false;
            case "enable" -> true;
            default -> user.enabled();
          };
      boolean frozen =
          switch (operation) {
            case "freeze" -> true;
            case "unfreeze" -> false;
            default -> user.frozen();
          };
      if (enabled == user.enabled() && frozen == user.frozen())
        throw new BusinessException(409, "账号已处于所选状态，请刷新后查看。");
      Sql.update(
          c,
          "UPDATE app_user SET enabled=?,frozen=?,row_version=row_version+1 WHERE id=?",
          enabled,
          frozen,
          userId);
      if (frozen || !enabled) {
        // 排他治理门控先于商品锁；只撤下新增交易入口，已预订商品继续随订单履约。
        try (var statement =
                Sql.prepare(
                    c,
                    "SELECT id,status,content_version FROM listing WHERE seller_id=? AND status IN"
                        + " ('AVAILABLE','PENDING_REVIEW') ORDER BY id FOR UPDATE",
                    userId);
            var rows = statement.executeQuery()) {
          while (rows.next()) {
            long item = rows.getLong(1);
            Sql.update(
                c,
                "INSERT INTO"
                    + " listing_event(listing_id,actor_id,action,label,reason,from_status,to_status,content_version,created_at)"
                    + " VALUES(?,?,'restriction','交易资格调整',?,?,'WITHDRAWN',?,?)",
                item,
                subject.userId(),
                reason,
                rows.getString(2),
                rows.getInt(3),
                LocalDateTime.now(clock));
            Sql.update(
                c,
                "UPDATE listing SET status='WITHDRAWN',row_version=row_version+1 WHERE id=?",
                item);
          }
        }
      }
    }

    @Override
    public String summary() {
      return switch (operation) {
            case "freeze" -> "冻结新增交易";
            case "unfreeze" -> "恢复新增交易资格";
            case "disable" -> "停用账户";
            default -> "启用账户";
          }
          + "：账号 #"
          + userId
          + "，"
          + reason;
    }
  }
}
