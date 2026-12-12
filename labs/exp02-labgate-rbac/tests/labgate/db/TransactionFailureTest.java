package labgate.db;

import java.lang.reflect.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import labgate.core.AppException;

/** 所有 SQL 都由真实 H2 执行，只在 JDBC 生命周期的指定位置注入一次异常。 */
public final class TransactionFailureTest {
  private TransactionFailureTest() {}

  private static Database database(AtomicReference<String> fault) {
    return new Database(
        Path.of("build/test-data", UUID.randomUUID().toString(), "fault-db"),
        url -> {
          Connection actual = DriverManager.getConnection(url, "sa", "");
          return (Connection)
              Proxy.newProxyInstance(
                  Connection.class.getClassLoader(),
                  new Class<?>[] {Connection.class},
                  (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("commit") && fault.compareAndSet("COMMIT_BEFORE", ""))
                      throw new SQLException("Injected commit exception before delegate");
                    if (name.equals("rollback") && fault.compareAndSet("ROLLBACK", ""))
                      throw new SQLException("Injected rollback exception");
                    Object value;
                    try {
                      value = method.invoke(actual, args);
                    } catch (InvocationTargetException e) {
                      throw e.getCause();
                    }
                    if (name.equals("commit") && fault.compareAndSet("COMMIT_AFTER", ""))
                      throw new SQLException("Injected commit exception after actual commit");
                    if (name.equals("close") && fault.compareAndSet("CLOSE", ""))
                      throw new SQLException("Injected release exception after actual close");
                    return value;
                  });
        });
  }

  private static void prepare(Database db) {
    db.tx(
        c -> {
          Sql.update(c, "CREATE TABLE tx_probe(id INT)");
          return null;
        });
  }

  public static boolean closeAfterCommit() {
    AtomicReference<String> fault = new AtomicReference<>("");
    try (Database db = database(fault)) {
      prepare(db);
      fault.set("CLOSE");
      String result =
          db.tx(
              c -> {
                Sql.update(c, "INSERT INTO tx_probe VALUES(1)");
                return "done";
              });
      return result.equals("done")
          && db.tx(c -> Sql.number(c, "SELECT COUNT(*) FROM tx_probe")) == 1;
    }
  }

  public static boolean uncertainCommit(boolean alreadyCommitted) {
    AtomicReference<String> fault = new AtomicReference<>("");
    try (Database db = database(fault)) {
      prepare(db);
      fault.set(alreadyCommitted ? "COMMIT_AFTER" : "COMMIT_BEFORE");
      try {
        db.tx(
            c -> {
              Sql.update(c, "INSERT INTO tx_probe VALUES(1)");
              return null;
            });
        return false;
      } catch (TransactionFailure e) {
        return e.outcome() == TransactionFailure.Outcome.UNKNOWN
            && !e.getMessage().contains("已回滚")
            && db.tx(c -> Sql.number(c, "SELECT COUNT(*) FROM tx_probe"))
                == (alreadyCommitted ? 1 : 0);
      }
    }
  }

  public static boolean rollbackFailure() {
    AtomicReference<String> fault = new AtomicReference<>("");
    try (Database db = database(fault)) {
      prepare(db);
      fault.set("ROLLBACK");
      try {
        db.tx(
            c -> {
              throw new AppException("PROBE", "业务拒绝");
            });
        return false;
      } catch (TransactionFailure e) {
        return e.outcome() == TransactionFailure.Outcome.UNKNOWN
            && e.getCause() instanceof AppException
            && e.getCause().getSuppressed().length == 1;
      }
    }
  }

  public static boolean confirmedRollback() {
    AtomicReference<String> fault = new AtomicReference<>("");
    try (Database db = database(fault)) {
      prepare(db);
      try {
        db.tx(
            c -> {
              Sql.update(c, "INSERT INTO tx_probe VALUES(1)");
              throw new SQLException("Injected work failure");
            });
        return false;
      } catch (TransactionFailure e) {
        return e.outcome() == TransactionFailure.Outcome.ROLLED_BACK
            && db.tx(c -> Sql.number(c, "SELECT COUNT(*) FROM tx_probe")) == 0;
      }
    }
  }
}
