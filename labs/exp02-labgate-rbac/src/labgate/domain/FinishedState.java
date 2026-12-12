package labgate.domain;

import java.util.Set;
import labgate.core.Checks;

public record FinishedState(String code) implements LoanState {
  public FinishedState {
    Checks.require(
        Set.of("RETURNED", "REJECTED", "CANCELLED").contains(code), "INVALID_STATE", "终态无效。");
  }
}
