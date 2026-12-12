package labgate.domain;

public final class SubmittedState implements LoanState {
  public String code() {
    return "SUBMITTED";
  }

  public LoanState approve() {
    return new ApprovedState();
  }

  public LoanState reject() {
    return new FinishedState("REJECTED");
  }

  public LoanState cancel() {
    return new FinishedState("CANCELLED");
  }
}
