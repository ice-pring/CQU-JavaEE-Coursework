package campusloop.persistence;

// 仅在数据库确认回滚后标记已回滚；提交异常和回滚失败保留待核验语义。
public final class TransactionFailure extends IllegalStateException {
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
          case NOT_STARTED -> "事务尚未开始";
          case ROLLED_BACK -> "事务已回滚";
          case UNKNOWN -> "事务结果待核验";
        },
        cause);
    this.outcome = outcome;
  }

  public Outcome outcome() {
    return outcome;
  }

  // 已确认未执行或回滚的短暂资源拥堵可重试；未知提交继续要求核验结果。
  public boolean retryable() {
    if (outcome == Outcome.UNKNOWN) return false;
    for (Throwable cause = getCause(); cause != null; cause = cause.getCause())
      if (cause instanceof java.sql.SQLTransientException || cause instanceof InterruptedException)
        return true;
    return false;
  }
}
