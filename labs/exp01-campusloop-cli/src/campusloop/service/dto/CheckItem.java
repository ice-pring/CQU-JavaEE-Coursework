package campusloop.service.dto;

/**
 * 一致性检查的单项结果。
 *
 * @param code       检查编号，例如 C02
 * @param description 检查项说明
 * @param passed     是否通过
 * @param relatedIds 关联的商品/订单/评价 ID；没有关联时为空字符串
 * @param reason     未通过时的原因；通过时为空字符串
 */
public record CheckItem(String code, String description, boolean passed, String relatedIds, String reason) {

    /** 通过项。 */
    public static CheckItem pass(String code, String description, String relatedIds) {
        return new CheckItem(code, description, true, relatedIds, "");
    }

    /** 失败项。 */
    public static CheckItem fail(String code, String description, String relatedIds, String reason) {
        return new CheckItem(code, description, false, relatedIds, reason);
    }

    public String describe() {
        StringBuilder builder = new StringBuilder();
        builder.append(passed ? "[通过]" : "[失败]").append(' ')
                .append(code).append(' ').append(description)
                .append("｜关联：").append(relatedIds.isEmpty() ? "—" : relatedIds);
        if (!passed) {
            builder.append("｜原因：").append(reason);
        }
        return builder.toString();
    }
}
