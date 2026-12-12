package campusloop.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 授权公平门控的等待、可中断退出与恢复在真实连接池前验证。
final class DatabaseGateTest {
  @TempDir Path directory;

  @Test
  void blockedEntryTimesOutBeforeObtainingConnectionOrExecutingBusiness() throws Exception {
    try (var db = new Database(directory.resolve("bounded"), Duration.ofMillis(120))) {
      var pool = Executors.newSingleThreadExecutor();
      CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
      AtomicBoolean called = new AtomicBoolean();
      try {
        var owner =
            pool.submit(
                () ->
                    db.governance(
                        c -> {
                          entered.countDown();
                          try {
                            if (!release.await(5, TimeUnit.SECONDS))
                              throw new IllegalStateException("测试超时");
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                          }
                          return null;
                        }));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        long start = System.nanoTime();
        var failure =
            assertThrows(
                TransactionFailure.class,
                () ->
                    db.transaction(
                        c -> {
                          called.set(true);
                          return null;
                        }));
        assertEquals(TransactionFailure.Outcome.NOT_STARTED, failure.outcome());
        assertTrue(failure.retryable());
        assertFalse(called.get());
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 2000);
        release.countDown();
        owner.get(5, TimeUnit.SECONDS);
        assertEquals(
            1,
            db.<Integer>read(
                    c -> {
                      try (var statement = c.createStatement();
                          var r = statement.executeQuery("SELECT 1")) {
                        r.next();
                        return r.getInt(1);
                      }
                    })
                .intValue());
      } finally {
        release.countDown();
        pool.shutdownNow();
      }
    }
  }

  @Test
  void interruptedWaitPreservesInterruptAndUncertainCommitIsNeverAutomaticRetry() throws Exception {
    try (var db = new Database(directory.resolve("interrupt"))) {
      Thread.currentThread().interrupt();
      try {
        var failure = assertThrows(TransactionFailure.class, () -> db.read(c -> null));
        assertEquals(TransactionFailure.Outcome.NOT_STARTED, failure.outcome());
        assertTrue(Thread.currentThread().isInterrupted());
      } finally {
        Thread.interrupted();
      }
      assertFalse(
          new TransactionFailure(
                  TransactionFailure.Outcome.UNKNOWN, new java.sql.SQLTimeoutException())
              .retryable());
      assertFalse(
          new TransactionFailure(
                  TransactionFailure.Outcome.ROLLED_BACK,
                  new java.sql.SQLIntegrityConstraintViolationException())
              .retryable());
      assertTrue(
          new TransactionFailure(
                  TransactionFailure.Outcome.ROLLED_BACK, new java.sql.SQLTimeoutException())
              .retryable());
    }
  }
}
