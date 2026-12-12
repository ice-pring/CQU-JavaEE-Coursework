package campusloop.application;

// 一笔订单只选择一种履约方式，快递地址编号仅用于生成提交时的快照。
public record DeliverySelection(String method, long addressId) {
  public DeliverySelection {
    if (!java.util.Set.of("PICKUP", "COURIER").contains(method))
      throw new BusinessException(422, "请选择一种交易方式。");
    if ("COURIER".equals(method) && addressId < 1) throw new BusinessException(422, "快递交易请选择收货地址。");
    if ("PICKUP".equals(method) && addressId != 0) throw new BusinessException(422, "自提订单请使用自提地点。");
  }

  public static DeliverySelection pickup() {
    return new DeliverySelection("PICKUP", 0);
  }

  public boolean courier() {
    return "COURIER".equals(method);
  }
}
