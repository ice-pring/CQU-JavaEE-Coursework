package campusloop;

import campusloop.persistence.Database;
import campusloop.persistence.Sql;

// 授权引擎的范围回归样本：保留两种历史技术角色，用于验证SQL与对象判定的一致性。
final class ScopedPolicyFixture {
  private ScopedPolicyFixture() {}

  static void install(Database database) {
    database.governance(
        c -> {
          Sql.update(
              c, "UPDATE auth_role SET enabled=TRUE WHERE code IN ('AUDITOR','CAMPUS_REVIEWER')");
          Sql.update(
              c,
              "UPDATE app_user SET enabled=TRUE,account_kind=CASE WHEN id=8 THEN 'ADMIN' ELSE"
                  + " 'REVIEWER' END WHERE id IN (7,8)");
          Sql.update(c, "INSERT INTO auth_user_role VALUES(7,'CAMPUS_REVIEWER'),(8,'AUDITOR')");
          Sql.update(
              c,
              "INSERT INTO auth_role_edge"
                  + " VALUES('REVIEWER','MEMBER'),('CAMPUS_REVIEWER','MEMBER'),('AUDITOR','MEMBER'),('ADMIN','REVIEWER'),('ADMIN','AUDITOR')");
          Sql.update(c, "UPDATE auth_policy SET revision=1 WHERE singleton=1");
          return null;
        });
  }
}
