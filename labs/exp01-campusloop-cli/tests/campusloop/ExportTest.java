package campusloop.test;

import campusloop.domain.ConditionGrade;
import campusloop.domain.MemberKind;
import campusloop.domain.Texts;
import campusloop.service.AuthorizationException;
import campusloop.service.ExportException;
import campusloop.service.dto.ExportResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * P2（CSV 导出）：导出范围、内容、转义与只读性。
 *
 * <p>导出目录使用系统临时目录，避免污染项目目录。
 */
public final class ExportTest {

    private ExportTest() {
    }

    private static Path tempDirectory() {
        try {
            return Files.createTempDirectory("campusloop-export");
        } catch (IOException error) {
            throw new IllegalStateException("无法创建临时目录：" + error.getMessage(), error);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new IllegalStateException("无法读取导出文件：" + error.getMessage(), error);
        }
    }

    /** 按 CSV 结构读取，保留引号内的原始 CR/LF，并要求记录分隔符是 CRLF。 */
    private static List<List<String>> rows(String content) {
        Assertions.isTrue(content.startsWith("\uFEFF"), "CSV 必须有 UTF-8 BOM");
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int index = 1; index < content.length(); index++) {
            char value = content.charAt(index);
            if (quoted) {
                if (value == '"') {
                    if (index + 1 < content.length() && content.charAt(index + 1) == '"') {
                        cell.append('"');
                        index++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(value);
                }
            } else if (value == '"') {
                Assertions.equals(0, cell.length(), "CSV 包裹引号必须出现在字段开头");
                quoted = true;
            } else if (value == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (value == '\r') {
                Assertions.isTrue(index + 1 < content.length() && content.charAt(index + 1) == '\n',
                        "记录必须以 CRLF 结束");
                index++;
                row.add(cell.toString());
                rows.add(List.copyOf(row));
                row.clear();
                cell.setLength(0);
            } else {
                Assertions.isFalse(value == '\n', "未包裹的 LF 不能成为记录分隔符");
                cell.append(value);
            }
        }
        Assertions.isFalse(quoted, "CSV 的包裹引号必须闭合");
        Assertions.equals(0, cell.length(), "最后一条记录也必须以 CRLF 结束");
        Assertions.isTrue(row.isEmpty(), "最后一条记录不应残留字段");
        return rows;
    }

    /** 管理员导出全部订单：表头、行数、BOM 与快照内容都正确。 */
    public static void administratorExportsAllOrders() {
        TestFixture f = new TestFixture();
        String firstListing = f.approvedListing("订单商品一", "100.00");
        String firstOrderId = f.app().orderService().createOrder(f.buyer(), firstListing, true).id();
        String secondListing = f.approvedListing("订单商品二", "50.00");
        f.app().orderService().createOrder(f.outsider(), secondListing, true);

        Path directory = tempDirectory();
        ExportResult result = f.app().exportService().exportOrders(f.admin(), directory);
        Assertions.equals(2, result.rowCount(), "管理员应导出全部两条订单");
        Assertions.equals("全部订单", result.scopeLabel(), "范围说明应为全部订单");

        Path file = Path.of(result.filePath());
        Assertions.isTrue(Files.exists(file), "导出文件应存在");
        String content = read(file);
        Assertions.isTrue(content.startsWith("\uFEFF"), "文件应以 UTF-8 BOM 开头（便于 Excel 打开）");
        Assertions.isTrue(content.contains("订单ID,状态,买家ID"), "应包含中文表头");
        Assertions.isTrue(content.contains(firstOrderId), "应包含订单号");
        Assertions.isTrue(content.contains("订单商品一"), "应包含下单快照里的商品标题");
        Assertions.isTrue(content.contains("卖家声明无已知缺陷"), "应包含快照的缺陷声明");
        Assertions.isTrue(content.contains("100.00"), "应包含快照价格");
    }

    /** 校园用户只能导出本人参与的订单。 */
    public static void memberOnlyExportsOwnOrders() {
        TestFixture f = new TestFixture();
        String ownListing = f.approvedListing("本人参与的商品", "100.00");
        String ownOrderId = f.app().orderService().createOrder(f.buyer(), ownListing, true).id();
        String otherListing = f.approvedListing("与自己无关的商品", "60.00");
        String otherOrderId = f.app().orderService().createOrder(f.outsider(), otherListing, true).id();

        ExportResult result = f.app().exportService().exportOrders(f.buyer(), tempDirectory());
        Assertions.equals(1, result.rowCount(), "校园用户只应导出本人参与的订单");
        Assertions.equals("本人参与的订单", result.scopeLabel(), "范围说明应为本人参与的订单");

        String content = read(Path.of(result.filePath()));
        Assertions.isTrue(content.contains(ownOrderId), "应包含本人参与的订单");
        Assertions.isFalse(content.contains(otherOrderId), "不应包含与自己无关的订单");
    }

    /** 含逗号与引号的字段按 CSV 规则转义。 */
    public static void specialCharactersAreEscaped() {
        TestFixture f = new TestFixture();
        String title = "教材, 第二版 \"珍藏\"";
        String listingId = f.app().listingService()
                .publish(f.seller(), title, "教材", "30.00", ConditionGrade.GOOD, false, "", "东门")
                .id();
        f.app().listingService().approve(f.admin(), listingId);
        f.app().orderService().createOrder(f.buyer(), listingId, true);

        ExportResult result = f.app().exportService().exportOrders(f.admin(), tempDirectory());
        String content = read(Path.of(result.filePath()));
        Assertions.isTrue(content.contains("\"教材, 第二版 \"\"珍藏\"\"\""),
                "包含逗号与引号的字段应被双引号包裹且内部引号翻倍：" + content);
    }

    /** 未登录不能导出；导出是只读操作，不产生事件、不改动订单。 */
    public static void exportRequiresLoginAndChangesNothing() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "100.00");
        f.app().orderService().createOrder(f.buyer(), listingId, true);

        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().exportService().exportOrders(null, tempDirectory()), "未登录不能导出");

        int eventsBefore = f.app().auditService().eventCount();
        int ordersBefore = f.app().store().orders().count();
        f.app().exportService().exportOrders(f.admin(), tempDirectory());
        f.app().exportService().exportOrders(f.buyer(), tempDirectory());
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "导出不应产生事件");
        Assertions.equals(ordersBefore, f.app().store().orders().count(), "导出不应改动订单");
    }

    /** 字段内的 CR、LF、逗号与引号往返不丢失，最大长度缺陷声明仍是一个字段。 */
    public static void multilineFieldsRoundTripWithoutExtraRows() {
        TestFixture f = new TestFixture();
        String title = "教材,\r\n\"第二版\"\n附页\r校验";
        String prefix = "封面,\r\n\"磨损\"";
        String defect = prefix + "长".repeat(Texts.DEFECT_MAX - prefix.length());
        String pickup = "东门\r\n自提";
        String listingId = f.app().listingService().publish(f.seller(), title, "教材", "30.00",
                ConditionGrade.GOOD, true, defect, pickup).id();
        f.app().listingService().approve(f.admin(), listingId);
        f.app().orderService().createOrder(f.buyer(), listingId, true);

        ExportResult result = f.app().exportService().exportOrders(f.admin(), tempDirectory());
        List<List<String>> records = rows(read(Path.of(result.filePath())));
        Assertions.equals(2, records.size(), "字段内换行不能额外产生订单行");
        Assertions.equals(17, records.get(0).size(), "表头应有 17 列");
        Assertions.equals(17, records.get(1).size(), "含特殊字符的订单仍应有 17 列");
        Assertions.equals(title, records.get(1).get(7), "商品标题应完整往返");
        Assertions.equals(defect, records.get(1).get(10), "最大长度缺陷声明应完整往返");
        Assertions.equals(pickup, records.get(1).get(11), "多行交接地点应完整往返");
    }

    /** 固定时钟下连续导出不会互相覆盖，每份文件都只有一个 BOM。 */
    public static void repeatedExportsKeepSeparateFilesAndSingleBom() {
        TestFixture f = new TestFixture();
        String own = f.approvedListing("本人的商品", "100.00");
        f.app().orderService().createOrder(f.buyer(), own, true);
        String other = f.approvedListing("他人的商品", "50.00");
        f.app().orderService().createOrder(f.outsider(), other, true);
        Path directory = tempDirectory();

        ExportResult first = f.app().exportService().exportOrders(f.admin(), directory);
        String firstContent = read(Path.of(first.filePath()));
        ExportResult second = f.app().exportService().exportOrders(f.buyer(), directory);
        ExportResult third = f.app().exportService().exportOrders(f.admin(), directory);
        Assertions.notEquals(first.filePath(), second.filePath(), "同秒不同范围导出应得到不同文件");
        Assertions.notEquals(first.filePath(), third.filePath(), "同秒重复管理员导出应得到不同文件");
        Assertions.notEquals(second.filePath(), third.filePath(), "每次导出都应保留独立文件");
        Assertions.equals(firstContent, read(Path.of(first.filePath())), "后续导出不能覆盖首次结果");
        for (ExportResult result : List.of(first, second, third)) {
            String content = read(Path.of(result.filePath()));
            long bomCount = content.chars().filter(value -> value == '\uFEFF').count();
            Assertions.equals(1L, bomCount, "每份导出文件都只能有一个 BOM");
            Assertions.equals(result.rowCount() + 1, rows(content).size(), "导出不能附加此前记录");
        }
        try (var files = Files.list(directory)) {
            Assertions.isTrue(files.allMatch(file -> file.getFileName().toString().endsWith(".csv")),
                    "成功导出后不应遗留临时文件");
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    /** 结构转义不等于公式保护；疑似公式文本被加单引号，正常字段与业务快照不变。 */
    public static void formulaLikeFieldsAreExportedAsText() {
        TestFixture f = new TestFixture();
        String formulaBuyerId = f.app().userService()
                .register("formulaBuyer", TestFixture.PASSWORD, "=用户", MemberKind.STUDENT).id();
        var formulaBuyer = f.app().userService().demoLoginAs(formulaBuyerId);
        String listingId = f.app().listingService().publish(f.seller(), "=1+1", "教材", "30.00",
                ConditionGrade.GOOD, true, "@缺陷", "+东门").id();
        f.app().listingService().approve(f.admin(), listingId);
        String orderId = f.app().orderService().createOrder(formulaBuyer, listingId, true).id();
        f.app().orderService().cancel(formulaBuyer, orderId, "-取消");
        String[] titles = {"+SUM(1,2)", "-1+2", "@SUM(1,2)", "\u00A0=1+1", "\uFEFF=1+1",
                "普通=说明", "'已经是文本"};
        for (String title : titles) {
            String id = f.approvedListing(title, "30.00");
            f.app().orderService().createOrder(f.buyer(), id, true);
        }

        ExportResult result = f.app().exportService().exportOrders(f.admin(), tempDirectory());
        List<List<String>> records = rows(read(Path.of(result.filePath())));
        List<String> first = records.get(1);
        Assertions.equals("'=用户", first.get(3), "买家姓名的公式前缀应作文本保护");
        Assertions.equals("'=1+1", first.get(7), "标题的公式前缀应作文本保护");
        Assertions.equals("'@缺陷", first.get(10), "缺陷说明的公式前缀应作文本保护");
        Assertions.equals("'+东门", first.get(11), "交接地点的公式前缀应作文本保护");
        Assertions.equals("'-取消", first.get(16), "取消说明的公式前缀应作文本保护");
        for (int index = 0; index < titles.length; index++) {
            String expected = index < 5 ? "'" + titles[index] : titles[index];
            Assertions.equals(expected, records.get(index + 2).get(7), "可疑文本与普通文本应区别处理");
            Assertions.equals("30.00", records.get(index + 2).get(8), "正常数值字段不应被文本化");
        }
        Assertions.equals("=1+1", f.app().store().orders().findById(orderId).orElseThrow().snapshot().title(),
                "公式保护不能改写业务快照");
    }

    /** 用普通文件阻挡目录创建：不依赖操作系统权限，失败必须反馈并且不改变业务状态。 */
    public static void failedExportReportsIoErrorAndChangesNothing() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("失败路径商品", "100.00");
        String orderId = f.app().orderService().createOrder(f.buyer(), listingId, true).id();
        Path blocker = tempDirectory().resolve("not-a-directory");
        try {
            Files.writeString(blocker, "已有文件", StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
        int eventsBefore = f.app().auditService().eventCount();
        int ordersBefore = f.app().store().orders().count();
        var listingBefore = f.app().store().listings().findById(listingId).orElseThrow();
        var orderBefore = f.app().store().orders().findById(orderId).orElseThrow();
        try {
            f.app().exportService().exportOrders(f.admin(), blocker);
            throw new AssertionError("目录被文件占用时不能返回导出成功结果");
        } catch (ExportException error) {
            Assertions.isTrue(error.getMessage().contains("导出失败"), "错误应给出导出失败说明");
            Assertions.isTrue(error.getMessage().contains(blocker.toString()), "错误应指出失败目标路径");
            Assertions.isTrue(error.getCause() instanceof IOException, "错误应保留真实 I/O 失败原因");
        }
        Assertions.equals("已有文件", read(blocker), "失败不能破坏已有阻挡文件");
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "导出失败不应增加事件");
        Assertions.equals(ordersBefore, f.app().store().orders().count(), "导出失败不应增删订单");
        var listingAfter = f.app().store().listings().findById(listingId).orElseThrow();
        var orderAfter = f.app().store().orders().findById(orderId).orElseThrow();
        Assertions.equals(listingBefore.status(), listingAfter.status(), "导出失败不应变更商品状态");
        Assertions.equals(listingBefore.reservedOrderId(), listingAfter.reservedOrderId(),
                "导出失败不应改变预订绑定");
        Assertions.equals(orderBefore.status(), orderAfter.status(), "导出失败不应变更订单状态");
        Assertions.equals(orderBefore.snapshot(), orderAfter.snapshot(), "导出失败不应改写快照");
    }
}
