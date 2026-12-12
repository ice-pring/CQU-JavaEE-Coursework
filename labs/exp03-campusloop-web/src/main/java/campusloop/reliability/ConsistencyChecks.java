package campusloop.reliability;

import campusloop.authorization.PolicyState;
import campusloop.authorization.PolicyValidator;
import campusloop.jobs.ExportFiles;
import campusloop.persistence.Sql;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

// 组合检查树递归组织业务不变量；同次检查共享数据库快照。
public final class ConsistencyChecks {
  public record Finding(
      String code,
      String group,
      String label,
      String severity,
      long affected,
      String explanation,
      String samples) {}

  // 组合节点与叶检查共用同一协议，调用者通过根节点取得全部检查结果。
  public interface Check {
    List<Finding> inspect(Connection connection, LocalDateTime now, String group)
        throws SQLException;
  }

  // 组合节点递归展开子检查，并把所属分组路径传给叶节点以便定位问题。
  public record Group(String label, List<Check> children) implements Check {
    public Group {
      children = List.copyOf(children);
    }

    @Override
    public List<Finding> inspect(Connection c, LocalDateTime now, String parent)
        throws SQLException {
      List<Finding> result = new ArrayList<>();
      String path = parent.isEmpty() ? label : parent + " / " + label;
      for (Check child : children) result.addAll(child.inspect(c, now, path));
      return List.copyOf(result);
    }
  }

  private record QueryCheck(
      String code, String label, String query, String explanation, boolean warning, boolean timed)
      implements Check {
    @Override
    public List<Finding> inspect(Connection c, LocalDateTime now, String group)
        throws SQLException {
      Object[] arguments = timed ? new Object[] {now} : new Object[0];
      long affected;
      try (var statement =
              Sql.prepare(c, "SELECT COUNT(*) FROM (" + query + ") checked_rows", arguments);
          var rows = statement.executeQuery()) {
        rows.next();
        affected = rows.getLong(1);
      }
      List<String> ids = new ArrayList<>();
      if (affected > 0)
        try (var statement = Sql.prepare(c, query + " ORDER BY 1 LIMIT 8", arguments);
            var rows = statement.executeQuery()) {
          while (rows.next()) ids.add("#" + rows.getString(1));
        }
      return List.of(
          new Finding(
              code,
              group,
              label,
              affected == 0 ? "OK" : warning ? "WARNING" : "ERROR",
              affected,
              explanation,
              String.join("、", ids)));
    }
  }

  private static final class PolicyCheck implements Check {
    @Override
    public List<Finding> inspect(Connection c, LocalDateTime now, String group)
        throws SQLException {
      PolicyState policy = PolicyState.load(c);
      String error = "";
      if (!policy.users().isEmpty())
        try {
          new PolicyValidator().validate(policy);
        } catch (campusloop.application.BusinessException conflict) {
          error = conflict.getMessage();
        }
      return List.of(
          new Finding(
              "policy-constraints",
              group,
              "角色与管理员约束",
              error.isEmpty() ? "OK" : "ERROR",
              error.isEmpty() ? 0 : 1,
              "校验继承环、继承后的互斥以及最后有效管理员；空工作区等待首次注册。",
              error));
    }
  }

  private static QueryCheck check(String code, String label, String sql, String explanation) {
    return new QueryCheck(code, label, sql, explanation, false, false);
  }

  private record FileCheck(ExportFiles files) implements Check {
    @Override
    public List<Finding> inspect(Connection c, LocalDateTime now, String group)
        throws SQLException {
      long affected = 0;
      List<String> samples = new ArrayList<>();
      try (var statement =
              Sql.prepare(
                  c,
                  "SELECT id,file_token,byte_size FROM background_job WHERE status='SUCCEEDED'"
                      + " ORDER BY id");
          var rows = statement.executeQuery()) {
        while (rows.next()) {
          boolean valid = false;
          if (files != null)
            try {
              var path = files.complete(rows.getString(2));
              valid = Files.isRegularFile(path) && Files.size(path) == rows.getLong(3);
            } catch (IOException | IllegalArgumentException invalid) {
              // 作为检查结果返回具体任务，保留原始凭据。
            }
          if (!valid) {
            affected++;
            if (samples.size() < 8) samples.add("#" + rows.getLong(1));
          }
        }
      }
      return List.of(
          new Finding(
              "export-file",
              "导出任务与文件",
              "已发布文件存在且大小相符",
              affected == 0 ? "OK" : files == null ? "WARNING" : "ERROR",
              affected,
              files == null
                  ? "当前检查入口未配置文件目录；已发布记录需要在运行中心复核。"
                  : "核对服务器文件位置、存在性和字节数；发布与下载进一步校验SHA-256。",
              String.join("、", samples)));
    }
  }

  private final Group root;

  public ConsistencyChecks() {
    this(null);
  }

  public ConsistencyChecks(ExportFiles files) {
    root =
        new Group(
            "",
            List.of(
                new Group(
                    "交易资源",
                    List.of(
                        check(
                            "reservation-link",
                            "预订与订单指向一致",
                            "SELECT r.order_id FROM active_reservation r JOIN trade_order o ON"
                                + " o.id=r.order_id WHERE r.listing_id<>o.listing_id",
                            "每条有效预订指向同一件商品的订单。"),
                        check(
                            "open-reservation",
                            "进行中订单保有预订",
                            "SELECT o.id FROM trade_order o WHERE o.status IN"
                                + " ('REQUESTED','WAITING_HANDOVER','WAITING_CONFIRMATION') AND NOT"
                                + " EXISTS(SELECT 1 FROM active_reservation r WHERE r.order_id=o.id"
                                + " AND r.listing_id=o.listing_id)",
                            "等待接单、交接和确认的订单均保留唯一有效预订。"),
                        check(
                            "terminal-release",
                            "终态订单释放预订",
                            "SELECT o.id FROM trade_order o JOIN active_reservation r ON"
                                + " r.order_id=o.id WHERE o.status IN"
                                + " ('COMPLETED','CANCELLED','EXPIRED')",
                            "完成、取消和超时关闭后释放预订。"),
                        check(
                            "listing-reserved",
                            "商品预订状态相符",
                            "SELECT l.id FROM listing l WHERE (l.status='RESERVED' AND NOT"
                                + " EXISTS(SELECT 1 FROM active_reservation r WHERE"
                                + " r.listing_id=l.id)) OR (l.status<>'RESERVED' AND EXISTS(SELECT"
                                + " 1 FROM active_reservation r WHERE r.listing_id=l.id))",
                            "商品RESERVED状态与实际有效预订双向一致。"),
                        check(
                            "completed-sold",
                            "成交商品标记已售出",
                            "SELECT DISTINCT o.id FROM trade_order o JOIN listing l ON"
                                + " l.id=o.listing_id WHERE o.status='COMPLETED' AND"
                                + " l.status<>'SOLD'",
                            "完成的订单对应已售出商品。"))),
                new Group(
                    "内容与账号",
                    List.of(
                        check(
                            "listing-gallery",
                            "当前图集封面与顺序一致",
                            "SELECT l.id FROM listing l WHERE NOT EXISTS(SELECT 1 FROM"
                                + " listing_photo p WHERE p.listing_id=l.id AND p.position=0 AND"
                                + " p.image_path=l.image_path) OR (SELECT COUNT(*) FROM"
                                + " listing_photo p WHERE p.listing_id=l.id)<>(SELECT"
                                + " COALESCE(MAX(p.position),-1)+1 FROM listing_photo p WHERE"
                                + " p.listing_id=l.id)",
                            "当前商品保留1—6张连续排序的照片，第一张与封面一致。"),
                        check(
                            "order-gallery",
                            "订单完整保留下单图集",
                            "SELECT o.id FROM trade_order o WHERE NOT EXISTS(SELECT 1 FROM"
                                + " order_photo p WHERE p.order_id=o.id AND p.position=0 AND"
                                + " p.image_path=o.snapshot_image) OR (SELECT COUNT(*) FROM"
                                + " order_photo p WHERE p.order_id=o.id)<>(SELECT"
                                + " COALESCE(MAX(p.position),-1)+1 FROM order_photo p WHERE"
                                + " p.order_id=o.id)",
                            "订单图片顺序连续且快照封面一致，后续商品换图保留原交易证据。"),
                        check(
                            "snapshot-relation",
                            "快照版本与交易主体有效",
                            "SELECT o.id FROM trade_order o JOIN listing l ON l.id=o.listing_id"
                                + " WHERE o.seller_id<>l.seller_id OR o.buyer_id=o.seller_id OR"
                                + " o.content_version<1 OR o.content_version>l.content_version OR"
                                + " o.snapshot_price<=0",
                            "订单主体、正价格和快照内容版本符合来源商品。"),
                        check(
                            "feedback-eligibility",
                            "成交评价资格一致",
                            "SELECT f.id FROM trade_feedback f JOIN trade_order o ON"
                                + " o.id=f.order_id WHERE o.status<>'COMPLETED' OR"
                                + " f.buyer_id<>o.buyer_id OR f.seller_id<>o.seller_id",
                            "评价来自已完成订单的实际买家和卖家。"),
                        check(
                            "restricted-listings",
                            "交易限制与公开商品一致",
                            "SELECT l.id FROM listing l JOIN app_user u ON u.id=l.seller_id WHERE"
                                + " (u.frozen=TRUE OR u.enabled=FALSE) AND l.status IN"
                                + " ('AVAILABLE','PENDING_REVIEW')",
                            "冻结或停用卖家的在售与待审商品已联动下架。"),
                        new PolicyCheck())),
                new Group(
                    "事件与维护",
                    List.of(
                        check(
                            "event-registration",
                            "通知事件具有派生目标",
                            "SELECT e.id FROM notification_event e WHERE NOT EXISTS(SELECT 1 FROM"
                                + " notification_recipient r WHERE r.event_id=e.id) OR NOT"
                                + " EXISTS(SELECT 1 FROM notification_delivery d WHERE"
                                + " d.event_id=e.id) OR e.source_kind NOT IN ('ORDER','LISTING') OR"
                                + " (e.source_kind='ORDER' AND NOT EXISTS(SELECT 1 FROM order_event"
                                + " s WHERE s.id=e.source_event_id AND s.order_id=e.source_id)) OR"
                                + " (e.source_kind='LISTING' AND NOT EXISTS(SELECT 1 FROM"
                                + " listing_event s WHERE s.id=e.source_event_id AND"
                                + " s.listing_id=e.source_id))",
                            "每条已提交通知保留来源过程记录、收件人和观察者处理进度。"),
                        check(
                            "inbox-projection",
                            "已送达事件与收件箱一致",
                            "SELECT DISTINCT e.id FROM notification_event e JOIN"
                                + " notification_delivery d ON d.event_id=e.id AND"
                                + " d.observer_code='inbox-v1' WHERE d.delivered_at IS NOT NULL AND"
                                + " (EXISTS(SELECT 1 FROM notification_recipient r WHERE"
                                + " r.event_id=e.id AND NOT EXISTS(SELECT 1 FROM user_message m"
                                + " WHERE m.event_id=e.id AND m.user_id=r.user_id AND"
                                + " ((e.source_kind='ORDER' AND m.order_id=e.source_id AND"
                                + " m.listing_id IS NULL) OR (e.source_kind='LISTING' AND"
                                + " m.listing_id=e.source_id AND m.order_id IS NULL)))) OR"
                                + " EXISTS(SELECT 1 FROM user_message m WHERE m.event_id=e.id AND"
                                + " NOT EXISTS(SELECT 1 FROM notification_recipient r WHERE"
                                + " r.event_id=e.id AND r.user_id=m.user_id)))",
                            "送达标记、收件人和关联资源对应，消息唯一性由数据库约束保证。"),
                        new QueryCheck(
                            "overdue-queue",
                            "到期预订等待维护",
                            "SELECT id FROM trade_order WHERE status='REQUESTED' AND"
                                + " COALESCE(accept_deadline,DATEADD('MINUTE',30,created_at))<=?",
                            "列出检查快照中已到期、尚待维护器关闭的订单。",
                            true,
                            true))),
                new Group(
                    "导出任务与文件",
                    List.of(
                        check(
                            "export-slot",
                            "活动任务与容量槽一致",
                            "SELECT j.id FROM background_job j WHERE (j.status IN"
                                + " ('QUEUED','RUNNING','PUBLISHING','VERIFYING') AND NOT"
                                + " EXISTS(SELECT 1 FROM job_slot s WHERE s.job_id=j.id)) OR"
                                + " (j.status NOT IN ('QUEUED','RUNNING','PUBLISHING','VERIFYING')"
                                + " AND EXISTS(SELECT 1 FROM job_slot s WHERE s.job_id=j.id))",
                            "每个活动任务占用唯一容量槽，终态任务释放容量。"),
                        check(
                            "export-receipt",
                            "成功导出具有完整凭据",
                            "SELECT id FROM background_job WHERE status='SUCCEEDED' AND"
                                + " (rows_done<>total_rows OR rows_done<0 OR total_rows>20000 OR"
                                + " byte_size<1 OR byte_size>16777216 OR NOT"
                                + " REGEXP_LIKE(sha256,'^[0-9a-f]{64}$') OR source_time IS NULL OR"
                                + " started_at IS NULL OR finished_at IS NULL OR published_revision"
                                + " IS NULL)",
                            "成功任务保留完整行数、文件大小、SHA-256、各阶段时间和发布策略版本。"),
                        new FileCheck(files))),
                new Group(
                    "校园与履约",
                    List.of(
                        check(
                            "account-purpose",
                            "身份分配符合账号用途",
                            "SELECT DISTINCT u.id FROM app_user u JOIN auth_user_role r ON"
                                + " r.user_id=u.id WHERE r.role_code IN"
                                + " ('MEMBER','REVIEWER','ADMIN') AND r.role_code<>u.account_kind",
                            "三类专用身份与账号用途一致，授权调整在各自业务边界内执行。"),
                        check(
                            "courier-receiver",
                            "快递订单保留完整收货快照",
                            "SELECT id FROM trade_order WHERE delivery_method='COURIER' AND"
                                + " (receiver_name='' OR receiver_phone='' OR receiver_address='')",
                            "快递订单的收件人、手机与地址在下单事务中共同保存。"),
                        check(
                            "courier-shipment",
                            "发货状态具有完整寄件与运单信息",
                            "SELECT id FROM trade_order WHERE delivery_method='COURIER' AND status"
                                + " IN ('WAITING_CONFIRMATION','COMPLETED') AND (sender_name='' OR"
                                + " sender_phone='' OR sender_address='' OR carrier='' OR"
                                + " tracking_no='' OR shipped_at IS NULL)",
                            "已发货与已完成的快递订单保留寄件快照、快递公司、运单号和发货时间。"),
                        check(
                            "address-default",
                            "地址簿默认项唯一且存在",
                            "SELECT user_id FROM address_book GROUP BY user_id HAVING SUM(CASE WHEN"
                                + " is_default THEN 1 ELSE 0 END)<>1",
                            "非空地址簿恰好保留一条默认地址，同一用户的修改通过账号行锁串行提交。"))),
                new Group(
                    "商品咨询",
                    List.of(
                        check(
                            "conversation-sequence",
                            "消息序号、已读及删除边界一致",
                            "SELECT t.id FROM inquiry_thread t WHERE t.last_sequence<1 OR"
                                + " t.last_sequence<>(SELECT COUNT(*) FROM inquiry_message m WHERE"
                                + " m.thread_id=t.id) OR t.last_sequence<>(SELECT"
                                + " COALESCE(MAX(m.sequence_no),0) FROM inquiry_message m WHERE"
                                + " m.thread_id=t.id) OR t.buyer_read_sequence>t.last_sequence OR"
                                + " t.seller_read_sequence>t.last_sequence OR"
                                + " t.buyer_deleted_sequence NOT BETWEEN 0 AND t.last_sequence OR"
                                + " t.seller_deleted_sequence NOT BETWEEN 0 AND t.last_sequence",
                            "会话序号连续且与实际消息对应，双方已读和删除边界处于有效消息范围。"),
                        check(
                            "conversation-context",
                            "咨询主体与商品上下文有效",
                            "SELECT t.id FROM inquiry_thread t JOIN listing l ON l.id=t.listing_id"
                                + " WHERE t.buyer_id=t.seller_id OR t.seller_id<>l.seller_id OR"
                                + " t.context_version<1 OR t.context_version>l.content_version OR"
                                + " t.context_price<=0 OR EXISTS(SELECT 1 FROM inquiry_message m"
                                + " WHERE m.thread_id=t.id AND m.sender_id NOT IN"
                                + " (t.buyer_id,t.seller_id)) OR EXISTS(SELECT 1 FROM"
                                + " inquiry_request r JOIN inquiry_message m ON"
                                + " m.thread_id=r.thread_id AND m.sequence_no=r.sequence_no WHERE"
                                + " r.thread_id=t.id AND r.actor_id<>m.sender_id)",
                            "卖家来自真实商品，消息与幂等回执属于双方，建立时的价格及版本保持有效。")))));
  }

  public List<Finding> inspect(Connection c, LocalDateTime now) throws SQLException {
    return root.inspect(c, now, "");
  }
}
