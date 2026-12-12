package labgate.db;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import labgate.core.AppException;

/** 每个事务独占连接。策略行锁使鉴权与业务写入具有明确的线性化顺序。 */
public final class Database implements AutoCloseable {
  private final String url;
  private final Connections connections;
  private Connection anchor;
  private volatile boolean closed;

  @FunctionalInterface
  public interface Connections {
    Connection open(String url) throws SQLException;
  }

  public Database(Path file) {
    this(file, url -> DriverManager.getConnection(url, "sa", ""));
  }

  /** 可注入连接提供者；生产默认 DriverManager，验证时可对真实 H2 连接注入阶段故障。 */
  public Database(Path file, Connections connections) {
    this.connections = java.util.Objects.requireNonNull(connections);
    try {
      Path absolute = file.toAbsolutePath().normalize();
      labgate.core.Checks.require(
          !absolute.toString().contains(";"), "DATABASE_PATH", "数据库路径不能包含分号，避免与 JDBC 连接参数混淆。");
      Files.createDirectories(absolute.getParent());
      Class.forName("org.h2.Driver");
      url =
          "jdbc:h2:file:"
              + absolute.toString().replace('\\', '/')
              + ";DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=5000";
      anchor = open();
      try (InputStream stream = Database.class.getResourceAsStream("/schema.sql")) {
        Connection c = anchor;
        if (stream == null) throw new IOException("schema.sql missing");
        String script = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        for (String statement : script.split(";"))
          if (!statement.isBlank()) Sql.update(c, statement);
      }
    } catch (IOException | SQLException | ClassNotFoundException e) {
      if (anchor != null)
        try {
          anchor.close();
        } catch (SQLException close) {
          e.addSuppressed(close);
        }
      throw new AppException("DATABASE_OPEN", "无法打开数据库，请检查路径、驱动或是否已有另一个实例占用。", e);
    }
  }

  private Connection open() throws SQLException {
    if (closed) throw new SQLException("Database lifecycle already closed");
    return connections.open(url);
  }

  public <T> T tx(SqlWork<T> work) {
    Connection c = null;
    boolean started = false, commitAttempted = false;
    Throwable failure = null;
    try {
      c = open();
      c.setAutoCommit(false);
      started = true;
      // 先锁定唯一策略版本行，使授权读取与业务写入共享同一串行化顺序。
      Sql.number(c, "SELECT revision FROM policy_version WHERE singleton=1 FOR UPDATE");
      T result = work.run(c);
      // 驱动在提交时抛错可能发生于数据库已提交之后，此标记用于保留结果待核验状态。
      commitAttempted = true;
      c.commit();
      return result;
    } catch (SQLException | RuntimeException error) {
      boolean rolledBack = false;
      if (c != null && started) {
        try {
          c.rollback();
          rolledBack = true;
        } catch (SQLException rollback) {
          // 回滚异常附在原始故障上，保留业务失败与清理失败之间的因果关系。
          error.addSuppressed(rollback);
        }
      }
      RuntimeException reported;
      // 提交已经发起时，以UNKNOWN交给调用方核验，避免重试造成重复写入。
      if (commitAttempted || started && !rolledBack)
        reported = new TransactionFailure(TransactionFailure.Outcome.UNKNOWN, error);
      else if (error instanceof SQLException)
        reported =
            new TransactionFailure(
                started
                    ? TransactionFailure.Outcome.ROLLED_BACK
                    : TransactionFailure.Outcome.NOT_STARTED,
                error);
      else reported = (RuntimeException) error;
      failure = reported;
      throw reported;
    } catch (Error error) {
      failure = error;
      if (c != null && started)
        try {
          c.rollback();
        } catch (SQLException rollback) {
          error.addSuppressed(rollback);
        }
      throw error;
    } finally {
      if (c != null)
        try {
          c.close();
        } catch (SQLException release) {
          // 连接释放属于清理阶段，已成功提交的业务结果继续保持成功。
          if (failure != null) failure.addSuppressed(release);
          else
            labgate.core.AppLog.LOGGER.log(
                java.util.logging.Level.WARNING,
                "Transaction committed; releasing its connection failed. Do not repeat the business"
                    + " operation.",
                release);
        }
    }
  }

  public static long version(Connection c) throws SQLException {
    return Sql.number(c, "SELECT revision FROM policy_version WHERE singleton=1");
  }

  public static void changed(Connection c) throws SQLException {
    Sql.update(c, "UPDATE policy_version SET revision=revision+1 WHERE singleton=1");
  }

  @Override
  public void close() {
    if (closed) return;
    closed = true;
    try {
      if (anchor != null) anchor.close();
    } catch (SQLException e) {
      throw new AppException("DATABASE_CLOSE", "关闭数据库失败。", e);
    }
  }
}
