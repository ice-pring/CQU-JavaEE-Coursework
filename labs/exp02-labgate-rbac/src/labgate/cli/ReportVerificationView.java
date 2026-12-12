package labgate.cli;

import labgate.jobs.ReportVerification;

public final class ReportVerificationView {
  private ReportVerificationView() {}

  public static void show(ConsoleView v, ReportVerification report) {
    v.page();
    v.title("报告核验 / " + report.task().id());
    v.line(report.matches() ? v.style.good("一致 · 文件与生成凭据匹配") : v.style.bad("不一致 · 文件已变化，请重新生成"));
    v.paragraph(
        "生成用户 "
            + report.task().ownerId()
            + " · 激活角色 "
            + report.task().roleRoots()
            + " · 授权 v"
            + report.task().policyVersion());
    v.paragraph(
        "数据记录 "
            + report.receipt().dataRows()
            + " 条（不含表头） · 生成字节 "
            + report.receipt().bytes()
            + " · 实测字节 "
            + report.actual().bytes());
    v.paragraph("生成时间 " + report.receipt().generated());
    v.line(v.style.dim("生成 SHA-256"));
    v.line(report.receipt().sha256().substring(0, 32));
    v.line(report.receipt().sha256().substring(32));
    if (!report.matches()) {
      v.line(v.style.dim("实测 SHA-256"));
      v.line(report.actual().sha256().substring(0, 32));
      v.line(report.actual().sha256().substring(32));
    }
    v.line(v.style.dim("核验用于发现生成后的文件变化。"));
    v.paragraph("范围：仅含生成用户当时同时拥有查看和导出权限的记录。");
  }
}
