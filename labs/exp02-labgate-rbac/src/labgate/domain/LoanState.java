package labgate.domain;

import labgate.core.AppException;

/** 状态模式：由具体状态声明允许的借用迁移及相应行为。 */
public interface LoanState {
  String code();

  default LoanState approve() {
    throw invalid();
  }

  default LoanState reject() {
    throw invalid();
  }

  default LoanState issue() {
    throw invalid();
  }

  default LoanState giveBack() {
    throw invalid();
  }

  default LoanState cancel() {
    throw invalid();
  }

  private AppException invalid() {
    return new AppException(
        "INVALID_LOAN_STATE", "当前状态“" + LoanStates.label(code()) + "”不允许执行该操作。");
  }
}
