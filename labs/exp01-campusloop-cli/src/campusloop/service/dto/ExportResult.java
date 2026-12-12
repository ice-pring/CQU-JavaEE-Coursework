package campusloop.service.dto;

/**
 * 一次导出的结果。
 *
 * @param filePath  导出文件的绝对路径
 * @param rowCount  导出的数据行数（不含表头）
 * @param scopeLabel 导出范围说明，例如「全部订单」或「本人参与的订单」
 */
public record ExportResult(String filePath, int rowCount, String scopeLabel) {

    public String describe() {
        return "已导出 " + rowCount + " 行（" + scopeLabel + "）到 " + filePath;
    }
}
