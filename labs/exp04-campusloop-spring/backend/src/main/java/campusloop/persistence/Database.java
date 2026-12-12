package campusloop.persistence;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.h2.jdbcx.JdbcConnectionPool;

// 每次操作独占连接；治理门控与业务行锁分别承担授权顺序和资源竞争。
public final class Database implements AutoCloseable {
  @FunctionalInterface
  public interface Work<T> {
    T run(Connection connection) throws SQLException;
  }

  private final JdbcConnectionPool pool;
  private final Path directory;
  private final ReentrantReadWriteLock policyGate = new ReentrantReadWriteLock(true);
  private final long gateWaitNanos;

  public Database(Path file) {
    this(file, Duration.ofSeconds(5));
  }

  public Database(Path file, Duration gateWait) {
    directory = file.toAbsolutePath().getParent();
    if (gateWait.isNegative() || gateWait.isZero())
      throw new IllegalArgumentException("门控等待时限须为正数");
    gateWaitNanos = gateWait.toNanos();
    String url =
        "jdbc:h2:file:"
            + file.toAbsolutePath().toString().replace('\\', '/')
            + ";DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=3000";
    pool = JdbcConnectionPool.create(url, "sa", "");
    pool.setMaxConnections(12);
    pool.setLoginTimeout(5);
  }

  public Path directory() {
    return directory;
  }

  public <T> T read(Work<T> work) {
    var gate = policyGate.readLock();
    enter(gate);
    try (Connection connection = pool.getConnection()) {
      return work.run(connection);
    } catch (SQLException error) {
      throw new IllegalStateException("读取数据失败", error);
    } finally {
      gate.unlock();
    }
  }

  // 普通业务共用授权读门控，再由具体行锁协调同一对象上的竞争。
  public <T> T transaction(Work<T> work) {
    return commit(work, false, Connection.TRANSACTION_READ_COMMITTED);
  }

  // 权限治理独占门控，使授权预演及发布期间的策略和受保护业务保持同一基线。
  // 治理提交使用独占门控，等待先进入的普通业务事务结束后再变更权限。
  public <T> T governance(Work<T> work) {
    return commit(work, true, Connection.TRANSACTION_READ_COMMITTED);
  }

  // H2的SNAPSHOT覆盖关联表；普通可重复读仍可能首次读到另一张表的新版本。
  // 多条相关查询从一致的数据库视图读取，适合列表统计和信用画像聚合。
  public <T> T snapshot(Work<T> work) {
    return commit(work, false, org.h2.engine.IsolationLevel.SNAPSHOT.getJdbc());
  }

  private <T> T commit(Work<T> work, boolean governance, int isolation) {
    // 门控在取得连接前进入，治理等待期间不会先占用连接池配额。
    var gate = governance ? policyGate.writeLock() : policyGate.readLock();
    enter(gate);
    try {
      Connection connection;
      try {
        connection = pool.getConnection();
      } catch (SQLException error) {
        throw new TransactionFailure(TransactionFailure.Outcome.NOT_STARTED, error);
      }
      return JdbcTransaction.run(connection, isolation, work);
    } finally {
      gate.unlock();
    }
  }

  private void enter(Lock gate) {
    try {
      if (!gate.tryLock(gateWaitNanos, TimeUnit.NANOSECONDS))
        throw new TransactionFailure(
            TransactionFailure.Outcome.NOT_STARTED, new SQLTimeoutException("授权门控等待超时", "HYT00"));
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new TransactionFailure(TransactionFailure.Outcome.NOT_STARTED, interrupted);
    }
  }

  @Override
  public void close() {
    pool.dispose();
  }
}
