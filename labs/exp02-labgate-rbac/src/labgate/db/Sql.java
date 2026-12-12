package labgate.db;

import java.sql.*;
import java.util.*;

/** 仅接收固定 SQL 与独立绑定参数。连接的事务归调用者管理。 */
public final class Sql {
  private Sql() {}

  @FunctionalInterface
  public interface Row<T> {
    T map(ResultSet result) throws SQLException;
  }

  public static PreparedStatement statement(Connection c, String sql, Object... values)
      throws SQLException {
    PreparedStatement p = c.prepareStatement(sql);
    try {
      p.setQueryTimeout(5);
      for (int i = 0; i < values.length; i++) p.setObject(i + 1, values[i]);
      return p;
    } catch (SQLException error) {
      p.close();
      throw error;
    }
  }

  public static int update(Connection c, String sql, Object... values) throws SQLException {
    try (PreparedStatement p = statement(c, sql, values)) {
      return p.executeUpdate();
    }
  }

  public static <T> List<T> list(Connection c, String sql, Row<T> row, Object... values)
      throws SQLException {
    try (PreparedStatement p = statement(c, sql, values);
        ResultSet r = p.executeQuery()) {
      List<T> out = new ArrayList<>();
      while (r.next()) out.add(row.map(r));
      return List.copyOf(out);
    }
  }

  public static long number(Connection c, String sql, Object... values) throws SQLException {
    return list(c, sql, r -> r.getLong(1), values).stream().findFirst().orElse(0L);
  }

  public static String string(Connection c, String sql, Object... values) throws SQLException {
    return list(c, sql, r -> r.getString(1), values).stream().findFirst().orElse("");
  }
}
