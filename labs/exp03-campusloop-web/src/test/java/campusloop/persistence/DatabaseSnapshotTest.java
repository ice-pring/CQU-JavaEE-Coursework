package campusloop.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 确定性双连接交错：关联表首次读取也必须属于同一已提交版本。
final class DatabaseSnapshotTest {
  @TempDir Path directory;

  private Database initialized(String name) {
    var db = new Database(directory.resolve(name));
    db.read(
        c -> {
          try (var statement = c.createStatement()) {
            statement.execute("CREATE TABLE alpha(id INT PRIMARY KEY,v INT)");
            statement.execute("CREATE TABLE beta(id INT PRIMARY KEY,v INT)");
            statement.execute("INSERT INTO alpha VALUES(1,1)");
            statement.execute("INSERT INTO beta VALUES(1,1)");
          }
          return null;
        });
    return db;
  }

  private static int scalar(Connection c, String sql) throws SQLException {
    try (var statement = c.createStatement();
        var rows = statement.executeQuery(sql)) {
      rows.next();
      return rows.getInt(1);
    }
  }

  private static void completed(Future<?> work) {
    try {
      work.get(5, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    } catch (ExecutionException | TimeoutException failure) {
      throw new IllegalStateException(failure);
    }
  }

  @Test
  void firstReadOfSecondTableKeepsSnapshotAfterConcurrentCommit() {
    try (var db = initialized("cross-table")) {
      var executor = Executors.newSingleThreadExecutor();
      try {
        db.snapshot(
            c -> {
              assertEquals(1, scalar(c, "SELECT v FROM alpha WHERE id=1"));
              completed(
                  executor.submit(
                      () ->
                          db.transaction(
                              writer -> {
                                Sql.update(writer, "UPDATE alpha SET v=2 WHERE id=1");
                                Sql.update(writer, "UPDATE beta SET v=2 WHERE id=1");
                                return null;
                              })));
              // beta此前从未读取；普通REPEATABLE_READ会在这里得到新值2。
              assertEquals(1, scalar(c, "SELECT v FROM beta WHERE id=1"));
              assertEquals(1, scalar(c, "SELECT v FROM alpha WHERE id=1"));
              return null;
            });
        assertEquals(
            2, db.<Integer>read(c -> scalar(c, "SELECT v FROM beta WHERE id=1")).intValue());
      } finally {
        executor.shutdownNow();
      }
    }
  }

  @Test
  void countAndJoinedDetailKeepOldPredicateMembership() {
    try (var db = initialized("predicate")) {
      var executor = Executors.newSingleThreadExecutor();
      try {
        db.snapshot(
            c -> {
              assertEquals(1, scalar(c, "SELECT COUNT(*) FROM alpha WHERE v=1"));
              completed(
                  executor.submit(
                      () ->
                          db.transaction(
                              writer -> {
                                Sql.update(writer, "UPDATE alpha SET v=2 WHERE id=1");
                                Sql.update(writer, "INSERT INTO alpha VALUES(2,1)");
                                Sql.update(writer, "UPDATE beta SET v=2 WHERE id=1");
                                return null;
                              })));
              assertEquals(1, scalar(c, "SELECT COUNT(*) FROM alpha WHERE v=1"));
              assertEquals(
                  1,
                  scalar(
                      c,
                      "SELECT a.id FROM alpha a JOIN beta b ON b.id=a.id WHERE a.v=1 AND b.v=1"));
              return null;
            });
        assertEquals(
            2, db.<Integer>read(c -> scalar(c, "SELECT id FROM alpha WHERE v=1")).intValue());
      } finally {
        executor.shutdownNow();
      }
    }
  }
}
