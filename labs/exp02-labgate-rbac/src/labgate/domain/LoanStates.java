package labgate.domain;

import java.util.Map;
import labgate.core.AppException;

public final class LoanStates {
  private LoanStates() {}

  private static final Map<String, LoanState> STATES =
      Map.of(
          "SUBMITTED",
          new SubmittedState(),
          "APPROVED",
          new ApprovedState(),
          "BORROWED",
          new BorrowedState(),
          "RETURNED",
          new FinishedState("RETURNED"),
          "REJECTED",
          new FinishedState("REJECTED"),
          "CANCELLED",
          new FinishedState("CANCELLED"));

  public static LoanState of(String code) {
    LoanState s = STATES.get(code);
    if (s == null) throw new AppException("INVALID_STATE", "未知借用状态。");
    return s;
  }

  public static String label(String code) {
    return Map.of(
            "SUBMITTED",
            "待审批",
            "APPROVED",
            "待领用",
            "BORROWED",
            "借用中",
            "RETURNED",
            "已归还",
            "REJECTED",
            "已驳回",
            "CANCELLED",
            "已取消")
        .getOrDefault(code, code);
  }
}
