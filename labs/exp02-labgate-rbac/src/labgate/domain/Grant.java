package labgate.domain;

/** 授权范围随权限编码分别计算和合并。 */
public record Grant(String roleId, String permission, Scope scope, String assetId) {
  public Grant {
    assetId = assetId == null ? "" : assetId;
  }

  public String description() {
    return permission + " / " + scope.label() + (assetId.isEmpty() ? "" : " / " + assetId);
  }
}
