package labgate.auth;

import java.util.List;

public record Decision(
    boolean allowed, String code, String reason, long policyVersion, List<String> trace) {
  public Decision {
    trace = List.copyOf(trace);
  }
}
