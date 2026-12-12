package campusloop.persistence;

import java.sql.Connection;
import java.sql.SQLException;

// 单连接事务生命周期；成功提交后的资源释放异常只进入日志，保持已成功结果。
public final class JdbcTransaction {
  private JdbcTransaction() {}

  // 区分未开始、确认回滚及结果未知；调用者据此决定提示、核验与文件补偿。
  // 事务结果区分失败阶段，提交结果不确定时上层可引导用户查询回执。
  public static <T> T run(Connection c, int isolation, Database.Work<T> work) {
    boolean committed = false;
    Throwable primary = null;
    try {
      try {
        c.setTransactionIsolation(isolation);
        c.setAutoCommit(false);
      } catch (SQLException error) {
        throw new TransactionFailure(TransactionFailure.Outcome.NOT_STARTED, error);
      }
      T result;
      try {
        result = work.run(c);
      } catch (SQLException | RuntimeException | Error error) {
        try {
          c.rollback();
        } catch (SQLException rollback) {
          error.addSuppressed(rollback);
          throw new TransactionFailure(TransactionFailure.Outcome.UNKNOWN, error);
        }
        if (error instanceof RuntimeException runtime) throw runtime;
        if (error instanceof Error fatal) throw fatal;
        throw new TransactionFailure(TransactionFailure.Outcome.ROLLED_BACK, error);
      }
      try {
        // 业务回调完成后统一提交；提交确认成功之后，连接释放失败只记录日志。
        c.commit();
      } catch (SQLException error) {
        // commit抛错时，服务器可能已经提交；随后rollback成功也不能证明先前提交失败。
        try {
          c.rollback();
        } catch (SQLException rollback) {
          error.addSuppressed(rollback);
        }
        throw new TransactionFailure(TransactionFailure.Outcome.UNKNOWN, error);
      }
      committed = true;
      return result;
    } catch (RuntimeException | Error error) {
      primary = error;
      throw error;
    } finally {
      try {
        c.close();
      } catch (SQLException release) {
        if (primary != null) primary.addSuppressed(release);
        else
          System.getLogger(JdbcTransaction.class.getName())
              .log(
                  System.Logger.Level.WARNING,
                  committed ? "事务已提交，释放连接时发生异常" : "释放事务连接时发生异常",
                  release);
      }
    }
  }
}
