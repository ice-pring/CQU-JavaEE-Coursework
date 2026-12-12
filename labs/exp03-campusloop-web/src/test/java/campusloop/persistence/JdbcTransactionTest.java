package campusloop.persistence;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.BusinessException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

// 对JDBC故障时序注入可控连接，检查结果分类、异常保留和连接释放。
final class JdbcTransactionTest {
  private static final class Faults {
    boolean setup, commit, rollback, close, appliedBeforeCommitFailure;
    boolean committed, rolledBack, closed;

    Connection connection() {
      return (Connection)
          Proxy.newProxyInstance(
              Connection.class.getClassLoader(),
              new Class<?>[] {Connection.class},
              (proxy, method, args) -> {
                switch (method.getName()) {
                  case "setAutoCommit", "setTransactionIsolation" -> {
                    if (setup) throw new SQLException("setup");
                  }
                  case "commit" -> {
                    if (commit) {
                      committed = appliedBeforeCommitFailure;
                      throw new SQLException("commit");
                    }
                    committed = true;
                  }
                  case "rollback" -> {
                    if (rollback) throw new SQLException("rollback");
                    rolledBack = true;
                  }
                  case "close" -> {
                    closed = true;
                    if (close) throw new SQLException("close");
                  }
                  default -> throw new UnsupportedOperationException(method.getName());
                }
                return null;
              });
    }
  }

  @Test
  void confirmedSuccessRemainsSuccessWhenReleaseFails() {
    var f = new Faults();
    f.close = true;
    int result = JdbcTransaction.run(f.connection(), Connection.TRANSACTION_READ_COMMITTED, c -> 7);
    assertEquals(7, result);
    assertTrue(f.committed);
    assertTrue(f.closed);
    assertFalse(f.rolledBack);
  }

  @Test
  void setupFailureDoesNotRunBusiness() {
    var f = new Faults();
    f.setup = true;
    var invoked = new AtomicBoolean();
    var error =
        assertThrows(
            TransactionFailure.class,
            () ->
                JdbcTransaction.run(
                    f.connection(),
                    2,
                    c -> {
                      invoked.set(true);
                      return 1;
                    }));
    assertEquals(TransactionFailure.Outcome.NOT_STARTED, error.outcome());
    assertFalse(invoked.get());
    assertTrue(f.closed);
  }

  @Test
  void businessSqlFailureWithConfirmedRollbackIsRolledBack() {
    var f = new Faults();
    var error =
        assertThrows(
            TransactionFailure.class,
            () ->
                JdbcTransaction.run(
                    f.connection(),
                    2,
                    c -> {
                      throw new SQLException("business");
                    }));
    assertEquals(TransactionFailure.Outcome.ROLLED_BACK, error.outcome());
    assertTrue(f.rolledBack);
    assertTrue(f.closed);
  }

  @Test
  void ordinaryValidationFailureKeepsOriginalBusinessException() {
    var f = new Faults();
    var original = new BusinessException(409, "状态冲突");
    assertSame(
        original,
        assertThrows(
            BusinessException.class,
            () ->
                JdbcTransaction.run(
                    f.connection(),
                    2,
                    c -> {
                      throw original;
                    })));
    assertTrue(f.rolledBack);
    assertTrue(f.closed);
  }

  @Test
  void rollbackFailureMakesOutcomeUnknownAndKeepsBothCauses() {
    var f = new Faults();
    f.rollback = true;
    var original = new BusinessException(409, "状态冲突");
    var error =
        assertThrows(
            TransactionFailure.class,
            () ->
                JdbcTransaction.run(
                    f.connection(),
                    2,
                    c -> {
                      throw original;
                    }));
    assertEquals(TransactionFailure.Outcome.UNKNOWN, error.outcome());
    assertSame(original, error.getCause());
    assertEquals(1, original.getSuppressed().length);
    assertTrue(f.closed);
  }

  @Test
  void commitFailureIsUnknownEvenWhenFollowupRollbackSucceeds() {
    var f = new Faults();
    f.commit = true;
    f.appliedBeforeCommitFailure = true;
    var error =
        assertThrows(
            TransactionFailure.class, () -> JdbcTransaction.run(f.connection(), 2, c -> 1));
    assertEquals(TransactionFailure.Outcome.UNKNOWN, error.outcome());
    assertTrue(f.committed);
    assertTrue(f.rolledBack);
    assertTrue(f.closed);
  }

  @Test
  void closeFailureIsAttachedWithoutReplacingPrimaryFailure() {
    var f = new Faults();
    f.close = true;
    var original = new BusinessException(409, "主要错误");
    assertSame(
        original,
        assertThrows(
            BusinessException.class,
            () ->
                JdbcTransaction.run(
                    f.connection(),
                    2,
                    c -> {
                      throw original;
                    })));
    assertEquals("close", original.getSuppressed()[0].getMessage());
  }
}
