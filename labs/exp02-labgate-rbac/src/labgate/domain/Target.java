package labgate.domain;

/** collection 仅用于集合入口能力检查；集合内记录仍逐条执行同一授权引擎。 */
public record Target(
    String kind, String id, String ownerId, String labId, String assetId, boolean collection) {
  public static Target global() {
    return new Target("SYSTEM", "system", "", "", "", false);
  }

  public static Target catalog(String kind) {
    return new Target(kind, "collection", "", "", "", true);
  }

  public static Target asset(String id, String lab) {
    return new Target("ASSET", id, "", lab, id, false);
  }

  public static Target loan(String id, String owner, String lab, String asset) {
    return new Target("LOAN", id, owner, lab, asset, false);
  }

  public static Target job(String id, String owner) {
    return new Target("JOB", id, owner, "", "", false);
  }

  public static Target user(String id) {
    return new Target("USER", id, id, "", "", false);
  }
}
