package campusloop.jobs;

import campusloop.application.Passwords;
import campusloop.persistence.ReadSelection;

// 与任务一起持久化的筛选；无关筛选先规范化，重复受理按实际内容比较。
public record ExportRequest(
    ReportKind kind, String side, String state, String result, String keyword) {
  public ExportRequest {
    side = side == null || side.isBlank() ? "all" : side;
    state = state == null || state.isBlank() ? "all" : state;
    result = result == null || result.isBlank() ? "all" : result;
    keyword = keyword == null ? "" : keyword.trim();
    if (kind == ReportKind.TRADES) {
      ReadSelection.validateOrders(side, state, keyword);
      result = "all";
    } else {
      ReadSelection.validateAudit(keyword, result);
      side = "all";
      state = "all";
    }
  }

  public String fingerprint() {
    return Passwords.digest(
        kind.name() + "\n" + side + "\n" + state + "\n" + result + "\n" + keyword);
  }
}
