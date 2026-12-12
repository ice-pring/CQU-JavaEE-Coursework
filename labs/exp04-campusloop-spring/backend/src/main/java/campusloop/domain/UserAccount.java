package campusloop.domain;

// 请求身份只保存账号资料；订单中的买卖方资格由参与关系判断。
public record UserAccount(
    long id,
    String username,
    String name,
    String color,
    String campus,
    boolean enabled,
    boolean frozen,
    String kind) {
  public UserAccount(
      long id,
      String username,
      String name,
      String color,
      String campus,
      boolean enabled,
      boolean frozen) {
    this(id, username, name, color, campus, enabled, frozen, "MEMBER");
  }

  public String getKind() {
    return kind;
  }

  public boolean isStudent() {
    return "MEMBER".equals(kind);
  }

  // 账号种类表示使用的入口，标签与运行时可激活的授权角色分别处理。
  public String getKindLabel() {
    return switch (kind) {
      case "ADMIN" -> "管理员";
      case "REVIEWER" -> "审核员";
      default -> "校园用户";
    };
  }

  public long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getInitial() {
    if ("REVIEWER".equals(kind)) return "审";
    return name.substring(0, name.offsetByCodePoints(0, 1));
  }

  public String getUsername() {
    return username;
  }

  public String getColor() {
    return color;
  }

  public String getCampus() {
    return campus;
  }

  public boolean isFrozen() {
    return frozen;
  }
}
