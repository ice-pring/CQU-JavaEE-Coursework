package labgate.service;

import java.util.*;
import labgate.core.*;
import labgate.domain.*;

/** 备忘录的发起人：负责角色授权快照的创建、格式解释和恢复。 */
public final class RolePolicy {
  private final String roleId;
  private List<Grant> grants;

  public RolePolicy(String roleId, List<Grant> grants) {
    this.roleId = roleId;
    this.grants = List.copyOf(grants);
  }

  public List<Grant> grants() {
    return grants;
  }

  public PolicyMemento save() {
    StringBuilder b = new StringBuilder("LabGateRolePolicy/1\n");
    grants.stream()
        .sorted(Comparator.comparing(Grant::description))
        .forEach(
            g ->
                b.append(g.permission())
                    .append('\t')
                    .append(g.scope())
                    .append('\t')
                    .append(g.assetId())
                    .append('\n'));
    return new PolicyMemento(roleId, b.toString());
  }

  public void restore(PolicyMemento m) {
    Checks.require(
        roleId.equals(m.roleId()) && m.payload().startsWith("LabGateRolePolicy/1\n"),
        "SNAPSHOT_FORMAT",
        "快照版本或目标角色不匹配。");
    List<Grant> out = new ArrayList<>();
    try {
      for (String line : m.payload().split("\n")) {
        if (line.equals("LabGateRolePolicy/1") || line.isEmpty()) continue;
        String[] v = line.split("\t", -1);
        Checks.require(v.length == 3, "SNAPSHOT_FORMAT", "快照字段损坏。");
        out.add(new Grant(roleId, v[0], Scope.valueOf(v[1]), v[2]));
      }
    } catch (IllegalArgumentException e) {
      throw new AppException("SNAPSHOT_FORMAT", "快照范围损坏。", e);
    }
    grants = List.copyOf(out);
  }
}
