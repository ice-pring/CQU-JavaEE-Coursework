package labgate.jobs;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import labgate.auth.*;
import labgate.core.*;
import labgate.db.*;
import labgate.domain.*;
import labgate.io.CsvReader;

/** 先解析并暂存整批设备，再由模板方法在单个发布事务中完成授权复验与入库。 */
public final class ImportAssetsTask extends BackgroundTask {
  private final Path input;
  private final List<Asset> pending = new ArrayList<>();

  public ImportAssetsTask(TaskContext c, Path input) {
    super(c);
    this.input = input;
  }

  protected void prepare() throws Exception {
    Checks.require(
        Files.isRegularFile(input) && Files.size(input) <= 16_000_000,
        "IMPORT_FILE",
        "请选择不超过 16MB 的常规 UTF-8 CSV 文件。");
    Set<String> ids = new HashSet<>();
    // 准备阶段只积累候选设备；任何一行校验失败都会终止本批导入。
    try (CsvReader csv = new CsvReader(Files.newBufferedReader(input, StandardCharsets.UTF_8))) {
      List<String> header = csv.read();
      Checks.require(header != null && header.size() == 3, "CSV_HEADER", "需要三列表头：设备ID,设备名称,实验室ID。");
      Checks.require(
          header.equals(List.of("设备ID", "设备名称", "实验室ID")), "CSV_HEADER", "表头应为：设备ID,设备名称,实验室ID。");
      List<String> row;
      while ((row = csv.read()) != null) {
        Checks.require(row.size() == 3, "CSV_COLUMNS", "第 " + (pending.size() + 2) + " 行字段数量不符。");
        String id = row.get(0),
            name = Checks.text(row.get(1), "设备名称", 80),
            lab = Checks.text(row.get(2), "实验室ID", 30);
        Checks.require(
            id.matches("E[A-Z0-9_-]{2,24}") && ids.add(id),
            "CSV_DUPLICATE",
            "设备 ID 格式错误或在文件内重复：" + id);
        pending.add(new Asset(id, name, lab, "AVAILABLE", 1));
        Checks.require(pending.size() <= 20_000, "IMPORT_LIMIT", "单批导入上限为 20000 台设备。");
        // 分段检查让大文件能够响应撤权和取消，同时控制进度写入的频率。
        if (pending.size() % 250 == 0) context.checkpoint(pending.size(), 0, "校验输入记录");
      }
    }
    Checks.require(!pending.isEmpty(), "EMPTY_IMPORT", "文件没有设备记录。");
    context.checkpoint(pending.size(), pending.size(), "校验完成，等待原子入库");
  }

  protected String publish(Connection c) throws Exception {
    PolicyState p = PolicyState.load(c);
    Set<String> existing = new HashSet<>(Sql.list(c, "SELECT id FROM asset", r -> r.getString(1)));
    Set<String> labs = new HashSet<>(Sql.list(c, "SELECT id FROM lab", r -> r.getString(1)));
    // 排队期间台账和策略可能变化，按发布时的数据库状态重新核对整批记录。
    for (Asset a : pending) {
      Checks.require(!existing.contains(a.id()), "DUPLICATE_ASSET", "设备已经存在：" + a.id());
      Checks.require(labs.contains(a.labId()), "NOT_FOUND", "实验室不存在：" + a.labId());
      Decision d = context.engine().decide(p, context.actor(), "asset:import", a.target());
      Checks.require(d.allowed(), d.code(), d.reason());
    }
    // 每500条刷新一次JDBC批次；最终提交统一由外层事务完成，保持整批原子性。
    try (PreparedStatement statement =
        Sql.statement(c, "INSERT INTO asset VALUES(?,?,?,'AVAILABLE',1)")) {
      int n = 0;
      for (Asset a : pending) {
        statement.setString(1, a.id());
        statement.setString(2, a.name());
        statement.setString(3, a.labId());
        statement.addBatch();
        if (++n % 500 == 0) statement.executeBatch();
      }
      statement.executeBatch();
    }
    return "已原子导入 " + pending.size() + " 台设备";
  }
}
