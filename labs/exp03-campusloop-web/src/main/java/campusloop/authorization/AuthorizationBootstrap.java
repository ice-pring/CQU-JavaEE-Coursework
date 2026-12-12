package campusloop.authorization;

import campusloop.application.Passwords;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;

// 一次性迁移初始角色；后续启动保留治理结果，注册由注册事务显式授予基础角色。
public final class AuthorizationBootstrap {
  private AuthorizationBootstrap() {}

  public static void initialize(Database database, boolean demo) {
    if (database.read(
        c -> {
          try (var statement = Sql.prepare(c, "SELECT COUNT(*) FROM auth_policy");
              var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1) > 0;
          }
        })) return;
    String campusHash = demo ? Passwords.hash("Demo123!") : "",
        auditHash = demo ? Passwords.hash("Demo123!") : "";
    database.governance(
        c -> {
          Sql.update(
              c,
              "INSERT INTO auth_role(code,label)"
                  + " VALUES('MEMBER','校园用户'),('REVIEWER','内容审核员'),('CAMPUS_REVIEWER','校区审核员'),('AUDITOR','审计员'),('ADMIN','权限管理员')");
          for (Permission permission :
              java.util.List.of(
                  Permission.LISTING_PUBLISH,
                  Permission.LISTING_READ,
                  Permission.LISTING_EDIT,
                  Permission.ORDER_CREATE,
                  Permission.ORDER_READ,
                  Permission.ORDER_ACCEPT,
                  Permission.ORDER_HANDOVER,
                  Permission.ORDER_CONFIRM,
                  Permission.ORDER_CANCEL,
                  Permission.FEEDBACK,
                  Permission.PERSONAL,
                  Permission.CONVERSATION_READ,
                  Permission.CONVERSATION_SEND)) grant(c, "MEMBER", permission, "OWN");
          grant(c, "REVIEWER", Permission.REVIEW_READ, "ALL");
          grant(c, "REVIEWER", Permission.REVIEW_WRITE, "ALL");
          grant(c, "CAMPUS_REVIEWER", Permission.REVIEW_READ, "CAMPUS");
          grant(c, "CAMPUS_REVIEWER", Permission.REVIEW_WRITE, "CAMPUS");
          grant(c, "AUDITOR", Permission.AUDIT, "ALL");
          grant(c, "AUDITOR", Permission.ORDER_READ, "ALL");
          grant(c, "ADMIN", Permission.IAM, "ALL");
          grant(c, "ADMIN", Permission.ACCOUNT, "ALL");
          grant(c, "ADMIN", Permission.LISTING_READ, "ALL");
          grant(c, "ADMIN", Permission.SYSTEM_READ, "ALL");
          grant(c, "ADMIN", Permission.SYSTEM_OPERATE, "ALL");
          grant(c, "AUDITOR", Permission.SYSTEM_READ, "ALL");
          grant(c, "MEMBER", Permission.REPORT_MANAGE, "OWN");
          grant(c, "MEMBER", Permission.REPORT_EXPORT, "ALL");
          Sql.update(
              c,
              "INSERT INTO auth_role_edge"
                  + " VALUES('REVIEWER','MEMBER'),('CAMPUS_REVIEWER','MEMBER'),('AUDITOR','MEMBER'),('ADMIN','REVIEWER'),('ADMIN','AUDITOR')");
          if (demo) {
            Sql.update(
                c,
                "INSERT INTO"
                    + " app_user(id,username,display_name,password_hash,avatar_color,campus,initial_role)"
                    + " VALUES(7,'campusreview','虎溪校区审核员',?,'lavender','虎溪校区','CAMPUS_REVIEWER'),(8,'audit','审计员',?,'blue','沙坪坝校区','AUDITOR')",
                campusHash,
                auditHash);
          }
          Sql.update(
              c,
              "INSERT INTO auth_user_role(user_id,role_code) SELECT u.id,r.code FROM app_user u"
                  + " JOIN auth_role r ON r.code=u.initial_role");
          Sql.update(
              c,
              "INSERT INTO auth_managed_campus(user_id,campus) SELECT id,'虎溪校区' FROM app_user WHERE"
                  + " initial_role IN ('REVIEWER','CAMPUS_REVIEWER','ADMIN')");
          Sql.update(c, "INSERT INTO auth_policy VALUES(1,1)");
          return null;
        });
  }

  private static void grant(Connection c, String role, Permission permission, String scope)
      throws SQLException {
    Sql.update(
        c,
        "INSERT INTO auth_grant(role_code,permission_code,scope_kind,scope_ref) VALUES(?,?,?,'')",
        role,
        permission.code(),
        scope);
  }

  public static void member(Connection c, long user) throws SQLException {
    Sql.update(c, "INSERT INTO auth_user_role(user_id,role_code) VALUES(?,'MEMBER')", user);
  }
}
