package labgate.domain;

public final class ApprovedState implements LoanState {
  public String code() {
    return "APPROVED";
  }

  public LoanState issue() {
    return new BorrowedState();
  }

  public LoanState cancel() {
    return new FinishedState("CANCELLED");
  }
}
