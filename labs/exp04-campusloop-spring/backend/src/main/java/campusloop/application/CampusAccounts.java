package campusloop.application;

import campusloop.authorization.*;
import campusloop.persistence.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// 在籍名单的激活、工作账号开通与普通登录分别使用各自的凭据。
public final class CampusAccounts {
  private final Database database;
  private final Clock clock;

  public CampusAccounts(Database database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  public List<String> campuses() {
    return database.read(
        c -> {
          var result = new java.util.ArrayList<String>();
          try (var s = Sql.prepare(c, "SELECT name FROM campus ORDER BY sort_order");
              var r = s.executeQuery()) {
            while (r.next()) result.add(r.getString(1));
          }
          return List.copyOf(result);
        });
  }

  // 校园与工作入口按账号用途验证，错误统一返回，页面由认证结果进入对应工作区。
  // 校园用户与工作账号分入口验证，避免一个登录名从错误入口获得会话。
  public long login(String username, String password, boolean staff) {
    if (username == null
        || username.length() > 40
        || (!staff && !username.matches("[0-9]{8,20}"))
        || password == null
        || password.length() > 72) throw invalidLogin();
    return database.read(
        c -> {
          try (var s =
                  Sql.prepare(
                      c,
                      "SELECT id,password_hash,account_kind,enabled FROM app_user WHERE username=?",
                      username);
              var r = s.executeQuery()) {
            if (!r.next()
                || !Passwords.verify(password, r.getString(2))
                || !r.getBoolean(4)
                || staff == "MEMBER".equals(r.getString(3))) throw invalidLogin();
            return r.getLong(1);
          }
        });
  }

  private static BusinessException invalidLogin() {
    return new BusinessException(422, "账号或密码不正确，请核对登录入口与凭据。", "password");
  }

  // 名单凭据与学号一一核对；密码派生先完成，再在事务中消费一次性激活资格。
  // 激活使用名册事务，校验凭据后创建账号并记录本次使用结果。
  public long activate(String number, String credential, String name, String password) {
    if (number == null || !number.matches("[0-9]{8,20}"))
      throw new BusinessException(422, "请填写有效学号与激活凭据。", "username");
    if (credential == null || credential.length() > 80)
      throw new BusinessException(422, "请填写有效学号与激活凭据。", "credential");
    if (name == null || name.isBlank() || name.length() > 20)
      throw new BusinessException(422, "昵称请填写1—20个字。", "name");
    requirePassword(password);
    String hash = Passwords.hash(password);
    return database.governance(
        c -> {
          String campus;
          // 行锁使一次性激活凭据只能绑定一个账号，名单校区由服务端带入。
          try (var s =
                  Sql.prepare(
                      c, "SELECT * FROM student_roster WHERE student_no=? FOR UPDATE", number);
              var r = s.executeQuery()) {
            if (!r.next()
                || !r.getBoolean("eligible")
                || r.getObject("activated_user_id") != null
                || !Passwords.digest(credential).equals(r.getString("credential_hash")))
              throw new BusinessException(422, "学号或激活凭据无效，已激活账号请直接登录。", "credential");
            campus = r.getString("campus");
          }
          long id =
              Sql.insert(
                  c,
                  "INSERT INTO app_user(username,display_name,password_hash,avatar_color,campus)"
                      + " VALUES(?,?,?,'mint',?)",
                  number,
                  name.strip(),
                  hash,
                  campus);
          AuthorizationBootstrap.member(c, id);
          Sql.update(
              c,
              "UPDATE student_roster SET activated_user_id=?,credential_hash='' WHERE student_no=?",
              id,
              number);
          Sql.update(c, "UPDATE auth_policy SET revision=revision+1 WHERE singleton=1");
          audit(c, AccessSubject.assigned(id), "account:activate", id, "通过在籍名单激活校园账号");
          return id;
        });
  }

  // 管理员维护准入名单时生成激活凭据，供本人首次建立账号使用。
  public String addStudent(AccessSubject subject, String number, String name, String campus) {
    if (!number.matches("[0-9]{8,20}")
        || name.isBlank()
        || name.length() > 32
        || !campuses().contains(campus)) throw new BusinessException(422, "请核对学号、姓名和校区。");
    String credential = "CL-" + UUID.randomUUID();
    return database.governance(
        c -> {
          AccessControl.require(c, subject, Permission.ACCOUNT, AccessTarget.entryPoint());
          try (var s =
                  Sql.prepare(
                      c, "SELECT student_no FROM student_roster WHERE student_no=?", number);
              var r = s.executeQuery()) {
            if (r.next()) throw new BusinessException(409, "该学号已在名单中，请核对激活状态。");
          }
          Sql.update(
              c,
              "INSERT INTO student_roster(student_no,display_name,campus,credential_hash)"
                  + " VALUES(?,?,?,?)",
              number,
              name,
              campus,
              Passwords.digest(credential));
          audit(c, subject, "account:roster", subject.userId(), "录入在籍学生：" + number);
          return credential;
        });
  }

  public void addStaff(
      AccessSubject subject, String username, String name, String kind, String password) {
    if (!username.matches("[a-z][a-z0-9_]{2,23}")
        || name.isBlank()
        || name.length() > 20
        || !java.util.Set.of("REVIEWER", "ADMIN").contains(kind))
      throw new BusinessException(422, "工作账号使用3—24位字母、数字或下划线，请填写姓名并选择工作身份。");
    requirePassword(password);
    String hash = Passwords.hash(password);
    database.governance(
        c -> {
          AccessControl.require(c, subject, Permission.ACCOUNT, AccessTarget.entryPoint());
          try (var s = Sql.prepare(c, "SELECT id FROM app_user WHERE username=?", username);
              var r = s.executeQuery()) {
            if (r.next()) throw new BusinessException(409, "工作账号已存在。");
          }
          long id =
              Sql.insert(
                  c,
                  "INSERT INTO"
                      + " app_user(username,display_name,password_hash,avatar_color,campus,account_kind,initial_role)"
                      + " VALUES(?,?,?,'blue','虎溪校区',?,?)",
                  username,
                  name,
                  hash,
                  kind,
                  kind);
          Sql.update(c, "INSERT INTO auth_user_role VALUES(?,?)", id, kind);
          Sql.update(c, "UPDATE auth_policy SET revision=revision+1 WHERE singleton=1");
          audit(c, subject, "account:staff", id, "开通专用工作账号：" + username);
          return null;
        });
  }

  public List<Map<String, Object>> roster(AccessSubject subject) {
    return database.snapshot(
        c -> {
          AccessControl.require(c, subject, Permission.ACCOUNT, AccessTarget.entryPoint());
          var result = new java.util.ArrayList<Map<String, Object>>();
          try (var s =
                  Sql.prepare(
                      c,
                      "SELECT student_no,display_name,campus,activated_user_id,eligible FROM"
                          + " student_roster ORDER BY student_no LIMIT 100");
              var r = s.executeQuery()) {
            while (r.next())
              result.add(
                  Map.of(
                      "number",
                      r.getString(1),
                      "name",
                      r.getString(2),
                      "campus",
                      r.getString(3),
                      "activated",
                      r.getObject(4) != null,
                      "eligible",
                      r.getBoolean(5)));
          }
          return List.copyOf(result);
        });
  }

  private static void requirePassword(String password) {
    if (password == null || password.length() < 8 || password.length() > 72)
      throw new BusinessException(422, "密码请填写8—72个字符。", "password");
  }

  private void audit(Connection c, AccessSubject subject, String action, long id, String summary)
      throws SQLException {
    AuditStore.write(
        c,
        subject,
        action,
        AccessTarget.user(CatalogRepository.user(c, id)),
        "SUCCESS",
        PolicyState.actor(c, subject.userId()).revision(),
        summary,
        summary,
        clock);
  }
}
