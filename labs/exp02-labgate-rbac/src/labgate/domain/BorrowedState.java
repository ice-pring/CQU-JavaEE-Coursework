package labgate.domain;

public final class BorrowedState implements LoanState {
  public String code() {
    return "BORROWED";
  }

  public LoanState giveBack() {
    return new FinishedState("RETURNED");
  }
}
