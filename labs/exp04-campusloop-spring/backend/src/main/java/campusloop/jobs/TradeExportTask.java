package campusloop.jobs;

import campusloop.authorization.*;
import campusloop.domain.OrderStatus;
import campusloop.persistence.ReadSelection;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

// 交易导出沿用订单列表的范围、买卖视角、阶段与关键词口径。
public final class TradeExportTask extends ExportTask {
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  public TradeExportTask(JobService service, ExportJob job) {
    super(service, job);
  }

  @Override
  // 交易导出在授权快照中取数，以固定字段顺序交给 CSV 写入器。
  protected ExportDataset select(Connection c) throws SQLException {
    var request = job.request();
    var actor = job.actor().subject();
    var scope =
        AccessControl.scope(
            c,
            actor,
            Permission.ORDER_READ,
            new ScopePolicies.Columns("buyer_id", "seller_id", "snapshot_campus", "listing_id"));
    var selected =
        ReadSelection.orders(
            scope, actor.userId(), request.side(), request.state(), request.keyword(), true);
    try (var statement =
            Sql.prepare(
                c,
                "SELECT COUNT(*) FROM trade_order" + selected.where(),
                selected.arguments().toArray());
        var rows = statement.executeQuery()) {
      rows.next();
      bounded(rows.getLong(1));
    }
    List<List<String>> values = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                c,
                "SELECT o.*,b.display_name buyer_name,s.display_name seller_name FROM trade_order o"
                    + " JOIN app_user b ON b.id=o.buyer_id JOIN app_user s ON s.id=o.seller_id"
                    + selected.where()
                    + " ORDER BY o.id",
                selected.arguments().toArray());
        var rows = statement.executeQuery()) {
      while (rows.next())
        values.add(
            List.of(
                "CL-%06d".formatted(rows.getLong("id")),
                rows.getString("snapshot_title"),
                rows.getBigDecimal("snapshot_price").toPlainString(),
                OrderStatus.valueOf(rows.getString("status")).getLabel(),
                rows.getString("buyer_name"),
                rows.getString("seller_name"),
                rows.getString("snapshot_campus"),
                rows.getString("snapshot_pickup"),
                Integer.toString(rows.getInt("content_version")),
                rows.getObject("created_at", LocalDateTime.class).format(TIME),
                rows.getObject("updated_at", LocalDateTime.class).format(TIME)));
    }
    return new ExportDataset(
        List.of(
            "订单编号", "商品名称", "下单价格", "交易阶段", "买家", "卖家", "校区", "交接点", "商品内容版本", "创建时间", "最近更新时间"),
        values,
        LocalDateTime.now(service.clock()));
  }
}
