package labgate.db;

import java.sql.*;
import java.util.List;
import labgate.core.AppException;
import labgate.domain.*;

public final class Records {
  private Records() {}

  public static List<Asset> assets(Connection c) throws SQLException {
    return Sql.list(
        c,
        "SELECT * FROM asset ORDER BY lab_id,id",
        r ->
            new Asset(
                r.getString("id"),
                r.getString("name"),
                r.getString("lab_id"),
                r.getString("status"),
                r.getLong("version")));
  }

  public static Asset asset(Connection c, String id) throws SQLException {
    return Sql.list(
            c,
            "SELECT * FROM asset WHERE id=?",
            r ->
                new Asset(
                    r.getString("id"),
                    r.getString("name"),
                    r.getString("lab_id"),
                    r.getString("status"),
                    r.getLong("version")),
            id)
        .stream()
        .findFirst()
        .orElseThrow(() -> new AppException("NOT_FOUND", "设备不存在。"));
  }

  public static List<Loan> loans(Connection c) throws SQLException {
    return Sql.list(
        c,
        "SELECT * FROM loan ORDER BY created,id",
        r ->
            new Loan(
                r.getString("id"),
                r.getString("asset_id"),
                r.getString("owner_id"),
                r.getString("lab_id"),
                r.getString("purpose"),
                r.getString("status"),
                r.getString("created"),
                r.getLong("version")));
  }

  public static Loan loan(Connection c, String id) throws SQLException {
    return Sql.list(
            c,
            "SELECT * FROM loan WHERE id=?",
            r ->
                new Loan(
                    r.getString("id"),
                    r.getString("asset_id"),
                    r.getString("owner_id"),
                    r.getString("lab_id"),
                    r.getString("purpose"),
                    r.getString("status"),
                    r.getString("created"),
                    r.getLong("version")),
            id)
        .stream()
        .findFirst()
        .orElseThrow(() -> new AppException("NOT_FOUND", "申请不存在。"));
  }
}
