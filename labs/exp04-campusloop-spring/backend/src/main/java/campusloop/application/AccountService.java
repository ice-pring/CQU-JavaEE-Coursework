package campusloop.application;

import campusloop.authorization.*;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.util.Set;

// 可编辑资料限定为展示字段；并发打开的旧设置页通过资料版本识别。
public final class AccountService {
  private final Database database;

  public AccountService(Database database) {
    this.database = database;
  }

  public void update(
      long actor,
      int version,
      String suppliedName,
      String campus,
      String color,
      String suppliedBio) {
    update(AccessSubject.assigned(actor), version, suppliedName, campus, color, suppliedBio);
  }

  public void update(
      AccessSubject subject,
      int version,
      String suppliedName,
      String campus,
      String color,
      String suppliedBio) {
    long actor = subject.userId();
    String name = suppliedName == null ? "" : suppliedName.strip();
    String bio = suppliedBio == null ? "" : suppliedBio.strip();
    if (name.isEmpty() || name.length() > 20) throw new BusinessException(422, "昵称请填写1—20个字。");
    if (campus == null || !Set.of("虎溪校区", "沙坪坝校区").contains(campus))
      throw new BusinessException(422, "请选择所在校区。");
    if (color == null || !Set.of("mint", "blue", "peach", "lavender").contains(color))
      throw new BusinessException(422, "请选择一种头像颜色。");
    if (bio.length() > 200) throw new BusinessException(422, "个人简介最多填写200个字。");
    database.transaction(
        connection -> {
          AccessControl.require(
              connection,
              subject,
              Permission.PERSONAL,
              AccessTarget.user(CatalogRepository.user(connection, actor)));
          // 用账号编号和页面读取的行版本同时约束更新，防止另一标签页的旧内容覆盖新资料。
          int updated =
              Sql.update(
                  connection,
                  "UPDATE app_user SET"
                      + " display_name=?,campus=?,avatar_color=?,bio=?,row_version=row_version+1"
                      + " WHERE id=? AND row_version=?",
                  name,
                  campus,
                  color,
                  bio,
                  actor,
                  version);
          if (updated == 0) throw new BusinessException(409, "资料已在另一页面更新，请刷新后再保存。");
          return null;
        });
  }
}
