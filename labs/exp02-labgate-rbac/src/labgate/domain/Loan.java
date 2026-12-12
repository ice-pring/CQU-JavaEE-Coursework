package labgate.domain;

public record Loan(
    String id,
    String assetId,
    String ownerId,
    String labId,
    String purpose,
    String status,
    String created,
    long version) {
  public Target target() {
    return Target.loan(id, ownerId, labId, assetId);
  }
}
