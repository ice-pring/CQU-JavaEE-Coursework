package campusloop.domain;

import campusloop.application.BusinessException;

// 地址簿条目可编辑，订单只保存其中的文字快照。
public record PostalAddress(
    long id,
    long userId,
    String recipient,
    String phone,
    String region,
    String detail,
    boolean preferred,
    int version) {
  public PostalAddress {
    recipient = clean(recipient);
    phone = clean(phone);
    region = clean(region);
    detail = clean(detail);
    if (recipient.isEmpty() || recipient.length() > 32)
      throw new BusinessException(422, "收件人请填写1—32个字。");
    if (!phone.matches("(?:\\+86)?1[3-9][0-9]{9}"))
      throw new BusinessException(422, "请填写有效的中国大陆手机号码，可带+86区号。");
    if (region.isEmpty() || region.length() > 100 || detail.isEmpty() || detail.length() > 180)
      throw new BusinessException(422, "请填写完整的省市区与详细地址，分别最多100字和180字。");
  }

  private static String clean(String s) {
    return s == null ? "" : s.strip();
  }

  public long getId() {
    return id;
  }

  public String getRecipient() {
    return recipient;
  }

  public String getPhone() {
    return phone;
  }

  public String getRegion() {
    return region;
  }

  public String getDetail() {
    return detail;
  }

  public boolean isPreferred() {
    return preferred;
  }

  public int getVersion() {
    return version;
  }

  public String getFullAddress() {
    return region + " " + detail;
  }

  public String getMaskedPhone() {
    return phone.substring(0, phone.length() - 8) + "****" + phone.substring(phone.length() - 4);
  }
}
