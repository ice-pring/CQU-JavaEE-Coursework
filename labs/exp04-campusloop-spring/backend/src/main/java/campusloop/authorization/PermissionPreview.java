package campusloop.authorization;

import java.time.Instant;
import java.util.List;
import java.util.Set;

// 服务端预演令牌绑定创建者、会话、激活根、策略版本与有效期；页面只持有随机令牌。
public final class PermissionPreview {
  public record Impact(
      long userId,
      String userName,
      String permission,
      String permissionLabel,
      String target,
      boolean before,
      boolean after) {
    public long getUserId() {
      return userId;
    }

    public String getUserName() {
      return userName;
    }

    public String getPermissionLabel() {
      return permissionLabel;
    }

    public String getTarget() {
      return target;
    }

    public boolean isBefore() {
      return before;
    }

    public boolean isAfter() {
      return after;
    }
  }

  final String token, sessionDigest;
  final long owner, revision;
  final Set<String> roots;
  final boolean allRoles;
  final Instant expiresAt;
  final PolicyChange change;
  final String beforeEvidence, afterEvidence;
  final List<Impact> impacts;
  final long comparisons, changedListings;
  volatile Long committedRevision;

  PermissionPreview(
      String token,
      String sessionDigest,
      AccessSubject subject,
      long revision,
      Instant expiresAt,
      PolicyChange change,
      String beforeEvidence,
      String afterEvidence,
      List<Impact> impacts,
      long comparisons,
      long changedListings) {
    this.token = token;
    this.sessionDigest = sessionDigest;
    owner = subject.userId();
    roots = subject.roots();
    allRoles = subject.allRoles();
    this.revision = revision;
    this.expiresAt = expiresAt;
    this.change = change;
    this.beforeEvidence = beforeEvidence;
    this.afterEvidence = afterEvidence;
    this.impacts = List.copyOf(impacts);
    this.comparisons = comparisons;
    this.changedListings = changedListings;
  }

  public String getToken() {
    return token;
  }

  public long getRevision() {
    return revision;
  }

  public boolean isCommitted() {
    return committedRevision != null;
  }

  public long getCommittedRevision() {
    return committedRevision == null ? 0 : committedRevision;
  }

  public String getSummary() {
    return change.summary();
  }

  public String getExpiresLabel() {
    return expiresAt
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
  }

  public long getComparisons() {
    return comparisons;
  }

  public long getChangedListings() {
    return changedListings;
  }

  public long getGained() {
    return impacts.stream().filter(row -> !row.before() && row.after()).count();
  }

  public long getLost() {
    return impacts.stream().filter(row -> row.before() && !row.after()).count();
  }

  public long getAffectedUsers() {
    return impacts.stream().map(Impact::userId).distinct().count();
  }

  public List<Impact> getExamples() {
    return impacts.stream().limit(60).toList();
  }

  public long getChangedCount() {
    return impacts.size();
  }

  public String getBeforeEvidence() {
    return beforeEvidence;
  }

  public String getAfterEvidence() {
    return afterEvidence;
  }

  public String impactEvidence() {
    var evidence = new StringBuilder("完整授权变化\n");
    for (Impact row : impacts)
      evidence
          .append("账号 #")
          .append(row.userId())
          .append(" / ")
          .append(row.permission())
          .append(" / ")
          .append(row.target().replace("\n", "\\n").replace("\r", "\\r"))
          .append(" / ")
          .append(row.before() ? "允许" : "拒绝")
          .append(" → ")
          .append(row.after() ? "允许" : "拒绝")
          .append('\n');
    return evidence.toString();
  }
}
