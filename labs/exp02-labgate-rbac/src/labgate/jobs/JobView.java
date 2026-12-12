package labgate.jobs;

import labgate.domain.Target;

public record JobView(
    String id,
    String ownerId,
    String kind,
    String status,
    long processed,
    long total,
    String detail,
    String result,
    String created,
    long policyVersion,
    String roleRoots) {
  public Target target() {
    return Target.job(id, ownerId);
  }

  public boolean terminal() {
    return java.util.Set.of("SUCCEEDED", "FAILED", "CANCELLED").contains(status);
  }
}
