package campusloop.persistence;

import campusloop.application.AddressBook;
import campusloop.application.ShippingInput;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.Map;

// 收寄地址写入订单字段，后续地址簿编辑与删除均不影响交易历史。
public final class FulfillmentStore {
  private FulfillmentStore() {}

  // 验证收货地址属于买家后复制字段，避免地址簿后续修改改变订单含义。
  // 为未来的快递发货复制本次收件信息，之后修改地址簿不影响订单。
  public static void receiver(Connection c, long order, long buyer, long addressId)
      throws SQLException {
    var a = AddressBook.get(c, buyer, addressId);
    Sql.update(
        c,
        "UPDATE trade_order SET"
            + " delivery_method='COURIER',receiver_name=?,receiver_phone=?,receiver_address=? WHERE"
            + " id=?",
        a.recipient(),
        a.phone(),
        a.getFullAddress(),
        order);
  }

  // 发货时写入寄件地址的快照和运单信息，对应本单的一次交付。
  public static void ship(
      Connection c, long order, long seller, ShippingInput input, LocalDateTime now)
      throws SQLException {
    var a = AddressBook.get(c, seller, input.senderAddressId());
    Sql.update(
        c,
        "UPDATE trade_order SET"
            + " sender_name=?,sender_phone=?,sender_address=?,carrier=?,tracking_no=?,shipped_at=?"
            + " WHERE id=?",
        a.recipient(),
        a.phone(),
        a.getFullAddress(),
        input.carrier(),
        input.tracking(),
        now,
        order);
  }

  public static Map<String, Object> details(Connection c, long order) throws SQLException {
    try (var s = Sql.prepare(c, "SELECT * FROM trade_order WHERE id=?", order);
        var r = s.executeQuery()) {
      if (!r.next()) throw new SQLException("订单不存在");
      return Map.of(
          "receiverName",
          r.getString("receiver_name"),
          "receiverPhone",
          r.getString("receiver_phone"),
          "receiverAddress",
          r.getString("receiver_address"),
          "senderName",
          r.getString("sender_name"),
          "senderPhone",
          r.getString("sender_phone"),
          "senderAddress",
          r.getString("sender_address"),
          "carrier",
          r.getString("carrier"),
          "tracking",
          r.getString("tracking_no"),
          "shippedAt",
          r.getString("shipped_at") == null ? "" : r.getString("shipped_at"));
    }
  }
}
