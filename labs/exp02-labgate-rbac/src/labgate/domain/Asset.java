package labgate.domain;

public record Asset(String id, String name, String labId, String status, long version) {
  public Target target() {
    return Target.asset(id, labId);
  }
}
