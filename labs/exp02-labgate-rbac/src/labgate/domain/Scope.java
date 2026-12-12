package labgate.domain;

public enum Scope {
  OWN("本人"),
  LAB("负责实验室"),
  ALL("全部"),
  ASSET("指定设备");
  private final String label;

  Scope(String label) {
    this.label = label;
  }

  public String label() {
    return label;
  }
}
