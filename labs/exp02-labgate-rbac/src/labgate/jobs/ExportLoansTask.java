package labgate.jobs;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.sql.Connection;
import java.util.*;
import labgate.auth.*;
import labgate.db.*;
import labgate.domain.*;
import labgate.io.*;

public final class ExportLoansTask extends BackgroundTask {
  private Path staged, published;
  private ExportReceipt receipt;

  public ExportLoansTask(TaskContext c) {
    super(c);
  }
  /** 先读取授权范围内的借用，再在事务外生成文件及对应的输出凭据。 */
  protected void prepare() throws Exception {
    List<Loan> visible =
        context
            .db()
            .tx(
                c -> {
                  context.verify(c);
                  PolicyState p = PolicyState.load(c);
                  return Records.loans(c).stream()
                      .filter(
                          l ->
                              context
                                      .engine()
                                      .decide(p, context.actor(), "loan:read", l.target())
                                      .allowed()
                                  && context
                                      .engine()
                                      .decide(p, context.actor(), "report:export", l.target())
                                      .allowed())
                      .toList();
                });
    Files.createDirectories(context.exports());
    staged = Files.createTempFile(context.exports(), ".labgate-", ".tmp");
    published = context.exports().resolve(context.id() + "-loans.csv");
    var digest = FileDigest.algorithm();
    Writer w =
        new BufferedWriter(
            new OutputStreamWriter(
                new DigestOutputStream(Files.newOutputStream(staged), digest),
                StandardCharsets.UTF_8));
    CountingReportWriter rows =
        new CountingReportWriter(new FormulaSafeReportWriter(new CsvWriter(w)), 1);
    try (rows) {
      w.write('\uFEFF');
      rows.writeRow("申请ID", "设备ID", "申请人ID", "实验室ID", "用途", "状态", "创建时间", "内容版本");
      int count = 0;
      for (Loan loan : visible) {
        rows.writeRow(
            loan.id(),
            loan.assetId(),
            loan.ownerId(),
            loan.labId(),
            loan.purpose(),
            LoanStates.label(loan.status()),
            loan.created(),
            String.valueOf(loan.version()));
        if (++count % 250 == 0) context.checkpoint(count, visible.size(), "生成授权范围内报告");
      }
    }
    receipt =
        new ExportReceipt(
            context.id(),
            rows.dataRows(),
            Files.size(staged),
            HexFormat.of().formatHex(digest.digest()),
            context.clock().instant().toString());
    context.checkpoint(visible.size(), visible.size(), "报告已生成，等待授权检查与发布");
  }

  protected String publish(Connection c) throws Exception {
    Files.move(staged, published);
    Sql.update(
        c,
        "INSERT INTO export_receipt VALUES(?,?,?,?,?)",
        receipt.jobId(),
        receipt.dataRows(),
        receipt.bytes(),
        receipt.sha256(),
        receipt.generated());
    return published.toAbsolutePath().toString();
  }

  protected void cleanup(boolean keepPublished) throws Exception {
    if (staged != null) Files.deleteIfExists(staged);
    if (!keepPublished && published != null) Files.deleteIfExists(published);
  }
}
