package labgate.service;

import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import labgate.auth.*;
import labgate.core.*;
import labgate.db.*;
import labgate.domain.*;
import labgate.events.*;
import labgate.security.Passwords;

/** 用户、角色、权限及授权治理；所有修改经过相同的持久化约束。 */
public final class SecurityService {
  private final Database db;
  private final AccessGateway gate;
  private final AuthorizationEngine engine;
  private final PolicyValidator validator;
  private final Clock clock;
  private final Audit audit;
  private final EventBus events;
  private final Map<String, PermissionPreview> previews = new ConcurrentHashMap<>();

  public SecurityService(
      Database db,
      AccessGateway gate,
      AuthorizationEngine engine,
      Clock clock,
      Audit audit,
      EventBus events) {
    this.db = db;
    this.gate = gate;
    this.engine = engine;
    this.clock = clock;
    this.audit = audit;
    this.events = events;
    validator = new PolicyValidator(engine);
  }

  public Session login(String username, char[] password) {
    Checks.text(username, "用户名", 40);
    Session session =
        db.tx(
            c -> {
              var rows =
                  Sql.list(
                      c,
                      "SELECT id,password_hash,enabled FROM app_user WHERE username=?",
                      r -> List.of(r.getString(1), r.getString(2), String.valueOf(r.getBoolean(3))),
                      username);
              boolean ok =
                  !rows.isEmpty()
                      && Passwords.verify(password, rows.get(0).get(1))
                      && rows.get(0).get(2).equals("true");
              audit.append(
                  c,
                  ok ? rows.get(0).get(0) : null,
                  "login",
                  "session",
                  ok ? "SUCCESS" : "DENIED",
                  ok ? "登录成功" : "账号或口令无效",
                  Ids.next("Q"));
              return ok ? Session.all(rows.get(0).get(0)) : null;
            });
    Checks.require(session != null, "LOGIN_FAILED", "账号或口令无效，或账号已停用。");
    AppLog.LOGGER.info("Login success actor=" + session.userId());
    return session;
  }

  public User identity(Session session) {
    return db.tx(
        c -> {
          User u = PolicyState.load(c).users().get(session.userId());
          Checks.require(u != null && u.enabled(), "ACCOUNT_DISABLED", "账号已停用。");
          return u;
        });
  }

  public boolean can(Session session, String permission, Target target) {
    return db.tx(c -> engine.decide(PolicyState.load(c), session, permission, target).allowed());
  }

  public Set<String> capabilities(Session session) {
    return db.tx(
        c -> {
          PolicyState p = PolicyState.load(c);
          Set<String> result = new TreeSet<>();
          for (String code : p.permissions().keySet())
            if (engine.decide(p, session, code, Target.catalog("MENU")).allowed()) result.add(code);
          return Set.copyOf(result);
        });
  }

  public Decision explainTarget(Session s, String permission, String kind, String id) {
    return db.tx(
        c -> {
          Target target =
              switch (kind) {
                case "asset" -> Records.asset(c, id).target();
                case "loan" -> Records.loan(c, id).target();
                case "global" -> Target.global();
                default -> throw new AppException("INVALID_TARGET", "目标类型为 asset、loan 或 global。");
              };
          Decision d = engine.decide(PolicyState.load(c), s, permission, target);
          audit.append(
              c,
              s.userId(),
              "explain",
              target.id(),
              d.allowed() ? "ALLOW" : "DENIED",
              permission + " · " + d.reason(),
              Ids.next("Q"),
              String.join("\n", d.trace()));
          return d;
        });
  }

  public AuthorizationComparison compare(
      Session actor, String leftId, String rightId, String permission, String kind, String id) {
    return gate.global(
        actor,
        "iam:manage",
        "compare:" + permission,
        c -> {
          PolicyState p = PolicyState.load(c);
          User left = p.users().get(leftId), right = p.users().get(rightId);
          Checks.require(left != null && right != null, "NOT_FOUND", "待比较的用户不存在。");
          Checks.require(p.permissions().containsKey(permission), "NOT_FOUND", "权限编码不存在。");
          Target target =
              switch (kind) {
                case "asset" -> Records.asset(c, id).target();
                case "loan" -> Records.loan(c, id).target();
                case "global" -> Target.global();
                default -> throw new AppException("INVALID_TARGET", "目标类型为 asset、loan 或 global。");
              };
          Decision a = engine.decide(p, Session.all(leftId), permission, target);
          Decision b = engine.decide(p, Session.all(rightId), permission, target);
          audit.append(
              c,
              actor.userId(),
              "policy:compare",
              target.id(),
              "SUCCESS",
              "对照 " + leftId + " 与 " + rightId,
              Ids.next("Q"),
              "权限="
                  + permission
                  + "\n基线=当前分配角色全部激活；不是用户实际会话\n"
                  + leftId
                  + ": "
                  + a.code()
                  + "\n"
                  + String.join("\n", a.trace())
                  + "\n"
                  + rightId
                  + ": "
                  + b.code()
                  + "\n"
                  + String.join("\n", b.trace()));
          return new AuthorizationComparison(p.version(), permission, target, left, right, a, b);
        });
  }

  public Decision explain(Session session, String permission, Target target) {
    return db.tx(
        c -> {
          Decision d = engine.decide(PolicyState.load(c), session, permission, target);
          audit.append(
              c,
              session.userId(),
              "explain",
              target.id(),
              d.allowed() ? "ALLOW" : "DENIED",
              permission + " · " + d.reason(),
              Ids.next("Q"),
              String.join("\n", d.trace()));
          return d;
        });
  }

  public Session activate(Session session, Set<String> roles) {
    return db.tx(
        c -> {
          PolicyState p = PolicyState.load(c);
          User current = p.users().get(session.userId());
          Checks.require(current != null && current.enabled(), "ACCOUNT_DISABLED", "账号不存在或已停用。");
          Checks.require(
              p.assignments().getOrDefault(session.userId(), Set.of()).containsAll(roles),
              "ROLE_NOT_ASSIGNED",
              "只能激活已分配给本人的角色。");
          Session next = Session.selected(session.userId(), roles);
          Set<String> effective = p.effectiveRoles(next);
          for (var pair : p.conflicts())
            Checks.require(!effective.containsAll(pair), "ROLE_CONFLICT", "激活角色违反互斥约束。");
          audit.append(
              c,
              session.userId(),
              "session:activate",
              "session",
              "SUCCESS",
              "调整会话激活角色",
              Ids.next("Q"));
          return next;
        });
  }

  public Session activateAll(Session session) {
    return db.tx(
        c -> {
          PolicyState p = PolicyState.load(c);
          User current = p.users().get(session.userId());
          Checks.require(current != null && current.enabled(), "ACCOUNT_DISABLED", "账号不存在或已停用。");
          Session next = Session.all(session.userId());
          for (var conflict : p.conflicts())
            Checks.require(
                !p.effectiveRoles(next).containsAll(conflict), "ROLE_CONFLICT", "激活角色违反互斥约束。");
          audit.append(
              c,
              session.userId(),
              "session:activate",
              "session",
              "SUCCESS",
              "激活当前分配的全部角色",
              Ids.next("Q"));
          return next;
        });
  }

  public PolicyState policy(Session actor) {
    return gate.global(actor, "iam:manage", "policy", PolicyState::load);
  }

  public List<String> selfRoles(Session actor) {
    return db.tx(
        c -> {
          PolicyState p = PolicyState.load(c);
          return p.effectiveRoles(actor).stream()
              .sorted()
              .map(id -> id + " · " + p.roles().get(id).name())
              .toList();
        });
  }

  private <T> T change(Session s, String description, TransactionalAction<T> work) {
    String changeId = Ids.next("C");
    T result =
        gate.global(
            s,
            "iam:manage",
            description + " / " + changeId,
            c -> {
              // 策略校验、版本递增和前后证据随本次治理操作共同提交。
              PolicyState before = PolicyState.load(c);
              T value = work.run(c);
              validator.validate(PolicyState.load(c));
              Database.changed(c);
              PolicyState after = PolicyState.load(c);
              audit.append(
                  c,
                  s.userId(),
                  "policy:change",
                  description,
                  "SUCCESS",
                  "策略 v" + before.version() + " → v" + after.version(),
                  changeId,
                  "变更前\n"
                      + PolicyEvidence.render(before)
                      + "\n变更后\n"
                      + PolicyEvidence.render(after));
              return value;
            });
    // 事务提交成功后再通知，使后续请求能够读取通知所指向的新版本。
    events.publish(new AppEvent(s.userId(), "POLICY_CHANGED", "权限方案已提交；后续请求按新版本校验。"));
    return result;
  }

  public String createUser(Session s, String username, String name, String lab, char[] password) {
    Checks.require(
        username.matches("[a-zA-Z][a-zA-Z0-9_]{2,29}"),
        "INVALID_USERNAME",
        "用户名需为 3–30 位字母、数字或下划线，以字母开头。");
    Checks.text(name, "姓名", 60);
    String hash = Passwords.hash(password);
    return change(
        s,
        "create-user",
        c -> {
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM app_user WHERE username=?", username) == 0,
              "DUPLICATE_USER",
              "用户名已存在。");
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM lab WHERE id=?", lab) == 1,
              "NOT_FOUND",
              "实验室不存在。");
          String id = Ids.next("U");
          Sql.update(
              c, "INSERT INTO app_user VALUES(?,?,?,?,TRUE,?)", id, username, name, lab, hash);
          Sql.update(c, "INSERT INTO user_role VALUES(?,'R001')", id);
          return id;
        });
  }

  public void bootstrap(String username, String name, char[] password) {
    String hash = Passwords.hash(password);
    db.tx(
        c -> {
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM app_user") == 0, "BOOTSTRAP_CLOSED", "系统已初始化。");
          Checks.text(username, "管理员用户名", 30);
          Checks.text(name, "姓名", 60);
          Sql.update(
              c, "INSERT INTO app_user VALUES('U001',?,?, 'L001',TRUE,?)", username, name, hash);
          Sql.update(c, "INSERT INTO user_role VALUES('U001','R003')");
          audit.append(c, "U001", "bootstrap", "system", "SUCCESS", "建立首个管理员", Ids.next("Q"));
          return null;
        });
  }

  public boolean needsBootstrap() {
    return db.tx(c -> Sql.number(c, "SELECT COUNT(*) FROM app_user") == 0);
  }

  public void userEnabled(Session s, String id, boolean enabled) {
    change(
        s,
        "user-status:" + id,
        c -> {
          Checks.require(
              Sql.update(c, "UPDATE app_user SET enabled=? WHERE id=?", enabled, id) == 1,
              "NOT_FOUND",
              "用户不存在。");
          return null;
        });
  }

  public void updateUser(Session s, String id, String name, String lab) {
    Checks.text(name, "姓名", 60);
    change(
        s,
        "user-profile:" + id,
        c -> {
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM lab WHERE id=?", lab) == 1,
              "NOT_FOUND",
              "实验室不存在。");
          Checks.require(
              Sql.update(c, "UPDATE app_user SET display_name=?,lab_id=? WHERE id=?", name, lab, id)
                  == 1,
              "NOT_FOUND",
              "用户不存在。");
          return null;
        });
  }

  public void changePassword(Session s, char[] oldPassword, char[] newPassword) {
    String encoded = Passwords.hash(newPassword);
    gate.execute(
        s,
        "profile:manage",
        "password-change",
        c -> Target.user(s.userId()),
        c -> {
          String old = Sql.string(c, "SELECT password_hash FROM app_user WHERE id=?", s.userId());
          Checks.require(Passwords.verify(oldPassword, old), "PASSWORD_MISMATCH", "原口令校验失败。");
          Sql.update(c, "UPDATE app_user SET password_hash=? WHERE id=?", encoded, s.userId());
          Database.changed(c);
          return null;
        });
  }

  public void logout(Session s) {
    db.tx(
        c -> {
          audit.append(
              c, s.userId(), "logout", "session", "SUCCESS", "退出前台会话，后台任务身份保持独立", Ids.next("Q"));
          return null;
        });
  }

  public String createRole(Session s, String name) {
    Checks.text(name, "角色名称", 80);
    return change(
        s,
        "create-role",
        c -> {
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM app_role WHERE name=?", name) == 0,
              "DUPLICATE_ROLE",
              "角色名已存在。");
          String id = Ids.next("R");
          Sql.update(c, "INSERT INTO app_role VALUES(?,?,TRUE,FALSE)", id, name);
          return id;
        });
  }

  public void roleEnabled(Session s, String id, boolean enabled) {
    change(
        s,
        "role-status:" + id,
        c -> {
          Checks.require(
              Sql.update(c, "UPDATE app_role SET enabled=? WHERE id=?", enabled, id) == 1,
              "NOT_FOUND",
              "角色不存在。");
          return null;
        });
  }

  public void assign(Session s, String user, String role, boolean add) {
    change(
        s,
        "assignment:" + user + ":" + role,
        c -> {
          PolicyState p = PolicyState.load(c);
          Checks.require(
              p.users().containsKey(user) && p.roles().containsKey(role), "NOT_FOUND", "用户或角色不存在。");
          if (add)
            Sql.update(c, "MERGE INTO user_role KEY(user_id,role_id) VALUES(?,?)", user, role);
          else Sql.update(c, "DELETE FROM user_role WHERE user_id=? AND role_id=?", user, role);
          return null;
        });
  }

  public void manager(Session s, String user, String lab, boolean add) {
    change(
        s,
        "lab-manager:" + user + ":" + lab,
        c -> {
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM app_user WHERE id=?", user) == 1
                  && Sql.number(c, "SELECT COUNT(*) FROM lab WHERE id=?", lab) == 1,
              "NOT_FOUND",
              "用户或实验室不存在。");
          if (add)
            Sql.update(c, "MERGE INTO lab_manager KEY(user_id,lab_id) VALUES(?,?)", user, lab);
          else Sql.update(c, "DELETE FROM lab_manager WHERE user_id=? AND lab_id=?", user, lab);
          return null;
        });
  }

  public void inheritance(Session s, String senior, String junior, boolean add) {
    change(
        s,
        "inheritance:" + senior + ":" + junior,
        c -> {
          PolicyState p = PolicyState.load(c);
          Checks.require(
              !senior.equals(junior)
                  && p.roles().containsKey(senior)
                  && p.roles().containsKey(junior),
              "INVALID_ROLE_EDGE",
              "请选择两个不同且存在的角色。");
          if (add)
            Sql.update(c, "MERGE INTO role_edge KEY(senior,junior) VALUES(?,?)", senior, junior);
          else Sql.update(c, "DELETE FROM role_edge WHERE senior=? AND junior=?", senior, junior);
          return null;
        });
  }

  public void conflict(Session s, String a, String b, boolean add) {
    change(
        s,
        "role-conflict",
        c -> {
          PolicyState p = PolicyState.load(c);
          Checks.require(
              !a.equals(b) && p.roles().containsKey(a) && p.roles().containsKey(b),
              "INVALID_CONFLICT",
              "互斥关系需要两个不同角色。");
          String first = a.compareTo(b) < 0 ? a : b, second = a.compareTo(b) < 0 ? b : a;
          if (add)
            Sql.update(
                c,
                "MERGE INTO role_conflict KEY(first_role,second_role) VALUES(?,?)",
                first,
                second);
          else
            Sql.update(
                c, "DELETE FROM role_conflict WHERE first_role=? AND second_role=?", first, second);
          return null;
        });
  }

  public void permission(Session s, String code, String label, String kind) {
    permission(
        s,
        code,
        label,
        kind,
        kind.equals("RESOURCE") ? "ASSET" : kind.equals("DATA") ? "LOAN" : "SYSTEM");
  }

  public void permission(Session s, String code, String label, String kind, String targetKind) {
    Checks.code(code);
    Checks.text(label, "权限名称", 80);
    Checks.require(
        Set.of("MENU", "OPERATION", "RESOURCE", "DATA").contains(kind), "INVALID_KIND", "权限类型无效。");
    Checks.require(
        Set.of("SYSTEM", "ASSET", "LOAN", "JOB", "USER").contains(targetKind),
        "INVALID_TARGET",
        "目标类型无效。");
    change(
        s,
        "permission:" + code,
        c -> {
          var old = PolicyState.load(c).permissions().get(code);
          if (old == null)
            Sql.update(
                c,
                "INSERT INTO permission_def VALUES(?,?,?,?,FALSE)",
                code,
                label,
                kind,
                targetKind);
          else if (old.builtIn())
            Sql.update(c, "UPDATE permission_def SET label=? WHERE code=?", label, code);
          else {
            Checks.require(
                Sql.number(c, "SELECT COUNT(*) FROM role_grant WHERE permission_code=?", code) == 0
                    || old.kind().equals(kind) && old.targetKind().equals(targetKind),
                "PERMISSION_IN_USE",
                "已授权的自定义权限只能改名；更改语义前先撤销授权。");
            Sql.update(
                c,
                "UPDATE permission_def SET label=?,kind=?,target_kind=? WHERE code=?",
                label,
                kind,
                targetKind,
                code);
          }
          return null;
        });
  }

  public void deletePermission(Session s, String code) {
    change(
        s,
        "delete-permission:" + code,
        c -> {
          Permission p = PolicyState.load(c).permissions().get(code);
          Checks.require(p != null && !p.builtIn(), "BUILTIN_PERMISSION", "内置权限保留其编码；可修改显示名称。");
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM role_grant WHERE permission_code=?", code) == 0,
              "PERMISSION_IN_USE",
              "请先撤销引用此权限的角色授权。");
          Sql.update(c, "DELETE FROM permission_def WHERE code=?", code);
          return null;
        });
  }

  public void deleteRole(Session s, String role) {
    change(
        s,
        "delete-role:" + role,
        c -> {
          Role r = PolicyState.load(c).roles().get(role);
          Checks.require(r != null && !r.builtIn(), "BUILTIN_ROLE", "内置角色不能删除，可调整其授权或状态。");
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM user_role WHERE role_id=?", role) == 0
                  && Sql.number(
                          c,
                          "SELECT COUNT(*) FROM role_edge WHERE senior=? OR junior=?",
                          role,
                          role)
                      == 0
                  && Sql.number(
                          c,
                          "SELECT COUNT(*) FROM role_conflict WHERE first_role=? OR second_role=?",
                          role,
                          role)
                      == 0,
              "ROLE_IN_USE",
              "角色仍被分配、继承或互斥关系引用。");
          Sql.update(c, "DELETE FROM role_snapshot WHERE role_id=?", role);
          Sql.update(c, "DELETE FROM role_grant WHERE role_id=?", role);
          Sql.update(c, "DELETE FROM app_role WHERE id=?", role);
          return null;
        });
  }

  private void replace(Connection c, String role, List<Grant> grants) throws SQLException {
    PolicyState p = PolicyState.load(c);
    Checks.require(p.roles().containsKey(role), "NOT_FOUND", "角色不存在。");
    Set<Grant> unique = new HashSet<>();
    for (Grant g : grants) {
      Checks.require(
          role.equals(g.roleId()) && p.permissions().containsKey(g.permission()) && unique.add(g),
          "INVALID_GRANT",
          "授权角色、权限或重复项无效。");
      Checks.require(
          g.scope() != Scope.ASSET
              || Sql.number(c, "SELECT COUNT(*) FROM asset WHERE id=?", g.assetId()) == 1,
          "NOT_FOUND",
          "指定设备不存在。");
      Checks.require(
          (g.scope() == Scope.ASSET) == !g.assetId().isEmpty(), "INVALID_GRANT", "仅指定设备范围需要设备 ID。");
      String targetKind = p.permissions().get(g.permission()).targetKind();
      Set<Scope> allowed =
          switch (targetKind) {
            case "SYSTEM" -> Set.of(Scope.ALL);
            case "JOB", "USER" -> Set.of(Scope.OWN, Scope.ALL);
            case "ASSET" -> Set.of(Scope.LAB, Scope.ALL, Scope.ASSET);
            default -> Set.of(Scope.OWN, Scope.LAB, Scope.ALL, Scope.ASSET);
          };
      Checks.require(allowed.contains(g.scope()), "INVALID_SCOPE", "授权范围与权限目标类型不相容。");
      if (g.permission().equals("iam:manage")
          || p.permissions().get(g.permission()).kind().equals("MENU"))
        Checks.require(g.scope() == Scope.ALL, "INVALID_SCOPE", "系统管理与菜单权限使用 ALL 范围。");
    }
    // 候选授权全部校验通过后再替换该角色的授权集合。
    Sql.update(c, "DELETE FROM role_grant WHERE role_id=?", role);
    for (Grant g : grants)
      Sql.update(
          c,
          "INSERT INTO role_grant VALUES(?,?,?,?)",
          role,
          g.permission(),
          g.scope().name(),
          g.assetId());
  }
  /** 在保存点内临时应用候选授权并比较当前对象，计算结束后回滚候选变更。 */
  private PermissionPreview makePreview(Connection c, Session s, String role, List<Grant> proposed)
      throws SQLException {
    PolicyState before = PolicyState.load(c);
    List<Grant> old = before.grants().stream().filter(g -> g.roleId().equals(role)).toList();
    Savepoint save = c.setSavepoint();
    PermissionPreview preview;
    try {
      replace(c, role, proposed);
      PolicyState after = PolicyState.load(c);
      validator.validate(after);
      // 以数据库中实际存在的对象构造有限比较集，影响数量与当前业务数据对应。
      List<Target> targets = new ArrayList<>();
      targets.add(Target.global());
      Records.assets(c).forEach(a -> targets.add(a.target()));
      Records.loans(c).forEach(l -> targets.add(l.target()));
      targets.addAll(
          Sql.list(
              c,
              "SELECT id,owner_id FROM background_job",
              r -> Target.job(r.getString(1), r.getString(2))));
      before.users().keySet().forEach(id -> targets.add(Target.user(id)));
      targets.sort(Comparator.comparing(Target::kind).thenComparing(Target::id));
      Set<Grant> removed = new HashSet<>(old);
      removed.removeAll(proposed);
      Set<Grant> added = new HashSet<>(proposed);
      added.removeAll(old);
      Set<String> touched = new TreeSet<>();
      removed.forEach(g -> touched.add(g.permission()));
      added.forEach(g -> touched.add(g.permission()));
      Checks.require(!touched.isEmpty(), "NO_POLICY_CHANGE", "授权方案与当前一致，无需预演或提交。");
      List<User> candidates =
          before.users().values().stream()
              .filter(u -> before.effectiveRoles(Session.all(u.id())).contains(role))
              .sorted(Comparator.comparing(User::id))
              .toList();
      long comparisons = 0;
      for (String permission : touched)
        comparisons +=
            (long) candidates.size()
                * targets.stream()
                    .filter(t -> before.permissions().get(permission).targetKind().equals(t.kind()))
                    .count();
      Checks.require(comparisons <= 250_000, "PREVIEW_LIMIT", "本次全量预演超过交互计算上限，请按权限分步调整。");
      int changed = 0;
      Set<String> users = new TreeSet<>();
      List<String> samples = new ArrayList<>();
      // 两侧均以账号当前分配的全部角色为基线，逐用户、权限和对象比较授权结论。
      for (User u : candidates)
        for (String permission : touched)
          for (Target t : targets) {
            if (!before.permissions().get(permission).targetKind().equals(t.kind())) continue;
            boolean x = engine.decide(before, Session.all(u.id()), permission, t).allowed(),
                y = engine.decide(after, Session.all(u.id()), permission, t).allowed();
            if (x != y) {
              changed++;
              users.add(u.id());
              if (samples.size() < 24)
                samples.add(
                    u.name()
                        + " · "
                        + permission
                        + " · "
                        + t.id()
                        + " · "
                        + (x ? "允许 → 拒绝" : "拒绝 → 允许"));
            }
          }
      preview =
          new PermissionPreview(
              Ids.next("P"),
              s.userId(),
              role,
              before.version(),
              clock.instant().plusSeconds(300),
              old,
              proposed,
              changed,
              users,
              samples);
    } finally {
      // 先撤销候选策略，再保存预演记录和审计，预演计算与正式授权相互分离。
      c.rollback(save);
      c.releaseSavepoint(save);
    }
    previews.entrySet().removeIf(e -> !e.getValue().expires().isAfter(clock.instant()));
    Checks.require(previews.size() < 1000, "PREVIEW_BUSY", "预演数量达到上限，请稍后重试。");
    previews.put(preview.id(), preview);
    audit.append(
        c,
        s.userId(),
        "policy:preview",
        role,
        "SUCCESS",
        "预演 " + preview.id() + "，策略未修改",
        preview.id(),
        "变更前授权\n"
            + preview.before()
            + "\n提案授权\n"
            + preview.after()
            + "\n当前对象判定变化 "
            + preview.changedDecisions()
            + "\n"
            + String.join("\n", preview.samples()));
    return preview;
  }

  public PermissionPreview preview(Session s, String role, List<Grant> grants) {
    return gate.global(
        s, "iam:manage", "preview:" + role, c -> makePreview(c, s, role, List.copyOf(grants)));
  }
  /** 核对预演的创建人、有效期和策略版本，再提交候选授权。 */
  public void apply(Session s, String id) {
    change(
        s,
        "apply-preview:" + id,
        c -> {
          // 创建人、截止时刻与版本共同绑定一次预演所依据的授权上下文。
          PermissionPreview p = previews.get(id);
          Checks.require(
              p != null && p.ownerId().equals(s.userId()), "PREVIEW_NOT_FOUND", "预演不存在或不属于当前用户。");
          Checks.require(clock.instant().isBefore(p.expires()), "PREVIEW_EXPIRED", "预演已过期。");
          Checks.require(Database.version(c) == p.revision(), "STALE_PREVIEW", "权限版本已变化，请重新预演。");
          replace(c, p.roleId(), p.after());
          return null;
        });
    previews.remove(id);
  }

  public String snapshot(Session s, String role, String label) {
    Checks.text(label, "快照说明", 80);
    return gate.global(
        s,
        "iam:manage",
        "snapshot:" + role,
        c -> {
          PolicyState p = PolicyState.load(c);
          Checks.require(p.roles().containsKey(role), "NOT_FOUND", "角色不存在。");
          PolicyMemento m =
              new RolePolicy(
                      role, p.grants().stream().filter(g -> g.roleId().equals(role)).toList())
                  .save();
          String id = Ids.next("V");
          Sql.update(
              c,
              "INSERT INTO role_snapshot VALUES(?,?,?,?,?,?)",
              id,
              role,
              label,
              m.payload(),
              clock.instant().toString(),
              s.userId());
          return id;
        });
  }

  public List<List<String>> snapshots(Session s) {
    return gate.global(
        s,
        "iam:manage",
        "snapshots",
        c ->
            Sql.list(
                c,
                "SELECT id,role_id,label,created FROM role_snapshot ORDER BY created",
                r -> List.of(r.getString(1), r.getString(2), r.getString(3), r.getString(4))));
  }

  public PermissionPreview restorePreview(Session s, String id) {
    return gate.global(
        s,
        "iam:manage",
        "restore-preview:" + id,
        c -> {
          var rows =
              Sql.list(
                  c,
                  "SELECT role_id,payload FROM role_snapshot WHERE id=?",
                  r -> new PolicyMemento(r.getString(1), r.getString(2)),
                  id);
          Checks.require(!rows.isEmpty(), "NOT_FOUND", "授权快照不存在。");
          PolicyMemento m = rows.get(0);
          RolePolicy p = new RolePolicy(m.roleId(), List.of());
          p.restore(m);
          return makePreview(c, s, m.roleId(), p.grants());
        });
  }

  public List<String> health(Session s) {
    return gate.global(
        s,
        "iam:manage",
        "health",
        c -> {
          PolicyState p = PolicyState.load(c);
          validator.validate(p);
          List<String> out = new ArrayList<>();
          out.add("通过 · 角色继承无环");
          out.add("通过 · 角色互斥涵盖继承");
          out.add("通过 · 至少保留一个有效权限管理员");
          out.add("通过 · 用户角色与角色权限外键完整");
          out.add(
              (Sql.number(
                          c,
                          "SELECT COUNT(*) FROM role_grant g WHERE g.scope='ASSET' AND NOT"
                              + " EXISTS(SELECT 1 FROM asset a WHERE a.id=g.asset_id)")
                      == 0
                  ? "通过 · 指定设备引用有效"
                  : "失败 · 指定设备引用发现无效项"));
          out.add(
              "统计 · 用户 "
                  + p.users().size()
                  + " / 角色 "
                  + p.roles().size()
                  + " / 权限 "
                  + p.permissions().size()
                  + " / 策略 v"
                  + p.version());
          return List.copyOf(out);
        });
  }

  public List<List<String>> audits(Session s, int limit) {
    Checks.require(limit > 0 && limit <= 200, "INVALID_LIMIT", "审计查询数量为 1–200。");
    return gate.global(
        s,
        "audit:read",
        "audit-list",
        c ->
            Sql.list(
                c,
                "SELECT"
                    + " id,time_text,actor_id,action_code,target_id,outcome,reason,request_id,policy_revision"
                    + " FROM audit_entry ORDER BY id DESC LIMIT ?",
                r ->
                    List.of(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getString(5),
                        r.getString(6),
                        r.getString(7),
                        r.getString(8),
                        r.getString(9)),
                limit));
  }

  public List<String> auditDetail(Session s, long id) {
    return gate.global(
        s,
        "audit:read",
        "audit-detail:" + id,
        c -> {
          var rows =
              Sql.list(
                  c,
                  "SELECT"
                      + " actor_id,action_code,target_id,outcome,reason,request_id,policy_revision,evidence"
                      + " FROM audit_entry WHERE id=?",
                  r ->
                      List.of(
                          r.getString(1),
                          r.getString(2),
                          r.getString(3),
                          r.getString(4),
                          r.getString(5),
                          r.getString(6),
                          r.getString(7),
                          r.getString(8)),
                  id);
          Checks.require(!rows.isEmpty(), "NOT_FOUND", "审计记录不存在。");
          return rows.get(0);
        });
  }
}
