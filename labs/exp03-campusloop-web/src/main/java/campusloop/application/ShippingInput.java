package campusloop.application;

// 发货凭据和订单动作一同提交，避免“已发货”状态缺少物流信息。
public record ShippingInput(long senderAddressId, String carrier, String tracking) {
  public ShippingInput {
    carrier = carrier == null ? "" : carrier.strip();
    tracking = tracking == null ? "" : tracking.strip();
    if (senderAddressId < 1) throw new BusinessException(422, "请选择寄件地址。");
    if (carrier.isEmpty() || carrier.length() > 40)
      throw new BusinessException(422, "快递公司请填写1—40个字。");
    if (!tracking.matches("[A-Za-z0-9][A-Za-z0-9-]{5,39}"))
      throw new BusinessException(422, "运单号请填写6—40位字母、数字或连字符。");
  }
}
