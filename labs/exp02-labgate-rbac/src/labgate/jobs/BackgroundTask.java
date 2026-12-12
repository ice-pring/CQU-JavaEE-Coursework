package labgate.jobs;

import java.sql.*;
import java.util.logging.*;
import labgate.core.*;
import labgate.db.*;
import labgate.events.AppEvent;

/** 模板方法模式：统一准备、发布、通知和清理流程，发布阶段采用受授权保护的事务。 */
public abstract class BackgroundTask implements Runnable {
  protected final TaskContext context;

  protected BackgroundTask(TaskContext context) {
    this.context = context;
  }

  protected abstract void prepare() throws Exception;

  protected abstract String publish(Connection c) throws Exception;

  /** keepPublished涵盖成功提交及提交结果待核验两种情况，用于保留可能已发布的文件。 */
  protected void cleanup(boolean keepPublished) throws Exception {}

  @Override
  public final void run() {
    boolean success = false;
    boolean uncertain = false;
    try {
      context
          .db()
          .tx(
              c -> {
                context.verify(c);
                Sql.update(
                    c,
                    "UPDATE background_job SET status='RUNNING',detail='正在处理',updated=? WHERE id=?",
                    context.clock().instant().toString(),
                    context.id());
                return null;
              });
      context.hooks().beforePrepare(context.id());
      context.checkpoint(0, 0, "开始准备");
      // 文件解析等耗时准备在发布事务外进行，由检查点持续复验身份与取消意图。
      prepare();
      context.hooks().beforePublish(context.id());
      // 发布结果、成功状态和完成审计共用一个事务，并在发布前再次核验授权。
      context
          .db()
          .tx(
              c -> {
                context.verify(c);
                String path;
                try {
                  path = publish(c);
                } catch (SQLException | RuntimeException e) {
                  throw e;
                } catch (Exception e) {
                  throw new AppException("TASK_PUBLISH", "任务结果发布失败。", e);
                }
                Sql.update(
                    c,
                    "UPDATE background_job SET"
                        + " status='SUCCEEDED',processed=total,detail='处理完成',result_path=?,updated=?,policy_revision=?"
                        + " WHERE id=?",
                    path,
                    context.clock().instant().toString(),
                    context.policyVersion(),
                    context.id());
                context
                    .audit()
                    .append(
                        c,
                        context.actor().userId(),
                        "task:complete",
                        context.id(),
                        "SUCCESS",
                        "后台任务完成",
                        Ids.next("Q"));
                return null;
              });
      success = true;
      // 提交完成后再派生通知，让通知对应已经可见的任务结果。
      context
          .events()
          .publish(
              new AppEvent(
                  context.actor().userId(),
                  "TASK_COMPLETED",
                  "任务 " + context.id() + " 已完成，可在任务中心查看结果。"));
    } catch (Exception error) {
      AppException described = TaskFailures.describe(error);
      String code = described.code();
      String message = described.getMessage();
      uncertain =
          error instanceof TransactionFailure t
              && t.outcome() == TransactionFailure.Outcome.UNKNOWN;
      // 待核验结果保留已发布文件；后续状态更新仅针对仍在排队或执行的记录。
      String status = code.equals("TASK_CANCELLED") ? "CANCELLED" : "FAILED";
      String outcome = uncertain ? "UNKNOWN" : status;
      if (error instanceof AppException
          && error.getCause() == null
          && error.getSuppressed().length == 0)
        AppLog.LOGGER.info("Task " + context.id() + " " + code + " " + message);
      else AppLog.LOGGER.log(Level.WARNING, "Task " + context.id() + " " + code, error);
      try {
        context
            .db()
            .tx(
                c -> {
                  Sql.update(
                      c,
                      "UPDATE background_job SET status=?,detail=?,updated=? WHERE id=? AND status"
                          + " IN('QUEUED','RUNNING')",
                      status,
                      message,
                      context.clock().instant().toString(),
                      context.id());
                  context
                      .audit()
                      .append(
                          c,
                          context.actor().userId(),
                          "task:finish",
                          context.id(),
                          outcome,
                          code + " · " + message,
                          Ids.next("Q"));
                  return null;
                });
      } catch (RuntimeException recordError) {
        labgate.core.AppLog.LOGGER.log(Level.SEVERE, "Cannot record task failure", recordError);
      }
      context
          .events()
          .publish(
              new AppEvent(
                  context.actor().userId(), outcome, "任务 " + context.id() + " · " + message));
    } finally {
      try {
        cleanup(success || uncertain);
      } catch (Exception e) {
        labgate.core.AppLog.LOGGER.log(Level.WARNING, "Task cleanup failed", e);
      }
    }
  }
}
