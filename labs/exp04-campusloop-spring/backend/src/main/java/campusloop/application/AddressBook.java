package campusloop.application;

import campusloop.authorization.*;
import campusloop.domain.PostalAddress;
import campusloop.persistence.*;
import java.sql.*;
import java.util.*;

// 同一用户的地址写入先锁账号行，默认地址与删除操作在一笔事务中完成。
public final class AddressBook {
  private final Database database;

  public AddressBook(Database database) {
    this.database = database;
  }

  public List<PostalAddress> list(AccessSubject subject) {
    return options(subject, Permission.PERSONAL);
  }

  public List<PostalAddress> forTrade(AccessSubject subject, boolean shipping) {
    return options(subject, shipping ? Permission.ORDER_HANDOVER : Permission.ORDER_CREATE);
  }

  private List<PostalAddress> options(AccessSubject subject, Permission permission) {
    return database.snapshot(
        c -> {
          AccessControl.require(c, subject, permission, AccessTarget.entryPoint());
          var result = new ArrayList<PostalAddress>();
          try (var s =
                  Sql.prepare(
                      c,
                      "SELECT * FROM address_book WHERE user_id=? ORDER BY is_default DESC,id",
                      subject.userId());
              var r = s.executeQuery()) {
            while (r.next()) result.add(map(r));
          }
          return List.copyOf(result);
        });
  }

  // 锁定地址所属账号后更新版本及默认项，使并发保存不会产生多个默认地址。
  // 同一用户的地址修改以账号行串行处理，默认地址切换和本次写入同一事务完成。
  public long save(AccessSubject subject, PostalAddress address) {
    return database.transaction(
        c -> {
          authorize(c, subject);
          lockOwner(c, subject.userId());
          if (address.userId() != subject.userId()) throw new BusinessException(404, "地址暂时找不到了。");
          boolean first;
          try (var s =
                  Sql.prepare(
                      c, "SELECT COUNT(*) FROM address_book WHERE user_id=?", subject.userId());
              var r = s.executeQuery()) {
            r.next();
            first = r.getInt(1) == 0;
            if (address.id() == 0 && r.getInt(1) >= 20)
              throw new BusinessException(422, "地址最多保存20条，请先整理已有地址。");
          }
          if (address.id() > 0) {
            var old = get(c, subject.userId(), address.id());
            if (old.version() != address.version())
              throw new BusinessException(409, "地址已更新，请刷新后再编辑。");
          }
          if (first || address.preferred())
            Sql.update(
                c,
                "UPDATE address_book SET is_default=FALSE,row_version=row_version+1 WHERE user_id=?"
                    + " AND is_default=TRUE AND id<>?",
                subject.userId(),
                address.id());
          if (address.id() == 0)
            return Sql.insert(
                c,
                "INSERT INTO address_book(user_id,recipient,phone,region,detail,is_default)"
                    + " VALUES(?,?,?,?,?,?)",
                subject.userId(),
                address.recipient(),
                address.phone(),
                address.region(),
                address.detail(),
                first || address.preferred());
          // 编辑默认地址时保留默认标记，避免单次编辑意外清空默认项。
          boolean preferred =
              address.preferred() || get(c, subject.userId(), address.id()).preferred();
          Sql.update(
              c,
              "UPDATE address_book SET"
                  + " recipient=?,phone=?,region=?,detail=?,is_default=?,row_version=row_version+1"
                  + " WHERE id=? AND user_id=?",
              address.recipient(),
              address.phone(),
              address.region(),
              address.detail(),
              preferred,
              address.id(),
              subject.userId());
          return address.id();
        });
  }

  // 删除仅作用于本人的地址簿条目，订单中已保存的收寄快照继续保留。
  public void remove(AccessSubject subject, long id, int version) {
    database.transaction(
        c -> {
          authorize(c, subject);
          lockOwner(c, subject.userId());
          var address = get(c, subject.userId(), id);
          if (address.version() != version) throw new BusinessException(409, "地址已更新，请刷新后再删除。");
          Sql.update(c, "DELETE FROM address_book WHERE id=? AND user_id=?", id, subject.userId());
          if (address.preferred())
            Sql.update(
                c,
                "UPDATE address_book SET is_default=TRUE,row_version=row_version+1 WHERE id=(SELECT"
                    + " MIN(id) FROM address_book WHERE user_id=?)",
                subject.userId());
          return null;
        });
  }

  // 订单选择地址时按地址编号和所属账号查询，避免引用其他用户的地址。
  public static PostalAddress get(Connection c, long owner, long id) throws SQLException {
    try (var s = Sql.prepare(c, "SELECT * FROM address_book WHERE id=? AND user_id=?", id, owner);
        var r = s.executeQuery()) {
      if (!r.next()) throw new BusinessException(404, "地址暂时找不到了。");
      return map(r);
    }
  }

  public static void lockOwner(Connection c, long id) throws SQLException {
    try (var s = Sql.prepare(c, "SELECT id FROM app_user WHERE id=? FOR UPDATE", id);
        var r = s.executeQuery()) {
      if (!r.next()) throw new BusinessException(401, "请重新登录。");
    }
  }

  private static void authorize(Connection c, AccessSubject subject) throws SQLException {
    AccessControl.require(
        c,
        subject,
        Permission.PERSONAL,
        AccessTarget.user(CatalogRepository.user(c, subject.userId())));
  }

  private static PostalAddress map(ResultSet r) throws SQLException {
    return new PostalAddress(
        r.getLong("id"),
        r.getLong("user_id"),
        r.getString("recipient"),
        r.getString("phone"),
        r.getString("region"),
        r.getString("detail"),
        r.getBoolean("is_default"),
        r.getInt("row_version"));
  }
}
