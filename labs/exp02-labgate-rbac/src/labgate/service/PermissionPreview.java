package labgate.service;

import java.time.Instant;
import java.util.*;
import labgate.domain.Grant;

/** 保存当前对象的授权差异，以及提交所需的创建人、基准版本和有效期。 */
public record PermissionPreview(
    String id,
    String ownerId,
    String roleId,
    long revision,
    Instant expires,
    List<Grant> before,
    List<Grant> after,
    int changedDecisions,
    Set<String> affectedUsers,
    List<String> samples) {
  public PermissionPreview {
    before = List.copyOf(before);
    after = List.copyOf(after);
    affectedUsers = Set.copyOf(affectedUsers);
    samples = List.copyOf(samples);
  }
}
