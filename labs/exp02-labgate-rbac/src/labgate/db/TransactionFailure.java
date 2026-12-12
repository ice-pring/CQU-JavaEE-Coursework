package labgate.db;

import labgate.core.AppException;

/** 区分事务结果；提交阶段出错不能仅凭一次 rollback 就断言原提交没有生效。 */
public final class TransactionFailure extends AppException {
  private static final long serialVersionUID = 1L;

  public enum Outcome {
    NOT_STARTED,
    ROLLED_BACK,
    UNKNOWN
  }

  private final Outcome outcome;

  public TransactionFailure(Outcome outcome, Throwable cause) {
    super(
        switch (outcome) {
          case NOT_STARTED -> "DATABASE_UNAVAILABLE";
          case ROLLED_BACK -> "DATABASE_ERROR";
          case UNKNOWN -> "DATABASE_OUTCOME_UNKNOWN";
        },
        switch (outcome) {
          case NOT_STARTED -> "无法建立数据库事务，本次操作未开始；请检查数据库或运行日志。";
          case ROLLED_BACK -> "数据库操作失败，本次事务已回滚。";
          case UNKNOWN -> "无法确认事务最终结果，请先核验操作记录，勿重复提交。";
        },
        cause);
    this.outcome = outcome;
  }

  public Outcome outcome() {
    return outcome;
  }
}
