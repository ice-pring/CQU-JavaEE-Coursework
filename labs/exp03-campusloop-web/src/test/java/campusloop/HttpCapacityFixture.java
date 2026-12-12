package campusloop;

import campusloop.persistence.*;
import java.nio.file.Path;
import java.time.Clock;

// 仅供隔离测量使用；准备文件后关闭连接，再由真实Tomcat接管。
public final class HttpCapacityFixture {
  private HttpCapacityFixture() {}

  public static void main(String[] args) throws Exception {
    try (var db = new Database(Path.of(args[0]).resolve("campusloop"))) {
      SeedData.initialize(db, Clock.systemDefaultZone(), true);
      db.transaction(
          c -> {
            for (int i = 0; i < 32; i++) {
              Sql.update(
                  c,
                  "INSERT INTO app_user(id,username,display_name,password_hash,avatar_color,campus)"
                      + " SELECT ?,?, ?,password_hash,'mint','虎溪校区' FROM app_user WHERE id=1",
                  100 + i,
                  Long.toString(20249000L + i),
                  "测量买家" + i);
              Sql.update(c, "INSERT INTO auth_user_role VALUES(?,'MEMBER')", 100 + i);
              Sql.update(
                  c,
                  "INSERT INTO"
                      + " student_roster(student_no,display_name,campus,credential_hash,activated_user_id)"
                      + " VALUES(?,?,'虎溪校区','',?)",
                  Long.toString(20249000L + i),
                  "测量买家" + i,
                  100 + i);
            }
            for (int i = 0; i < 2400; i++)
              Sql.update(
                  c,
                  "INSERT INTO"
                      + " listing(id,title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at)"
                      + " SELECT"
                      + " ?,title||?,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,'AVAILABLE',published_at"
                      + " FROM listing WHERE id=1",
                  10000 + i,
                  " · 容量样本" + i);
            Sql.update(
                c,
                "INSERT INTO listing_photo SELECT id,0,image_path FROM listing WHERE id BETWEEN"
                    + " 10000 AND 12399");
            return null;
          });
    }
  }
}
