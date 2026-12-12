package campusloop.service;

import campusloop.domain.Capability;
import campusloop.domain.MoneyRules;
import campusloop.domain.Order;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.service.dto.ExportResult;
import campusloop.service.dto.TimeText;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 导出服务（P2 选做功能之二）：把订单导出为 UTF-8 的 CSV 文件。
 *
 * <p>规则与边界：
 * <ul>
 *   <li>管理员导出全部订单，校园用户只导出**本人参与**的订单（权限仍在服务层判断）；</li>
 *   <li>导出内容来自订单与下单快照，与界面展示一致，不额外推算；</li>
 *   <li>文件写 UTF-8 带 BOM、行尾 CRLF，疑似公式字段加单引号按文本导出；</li>
 *   <li>同秒导出使用独立文件，写完临时文件后才发布 CSV，不覆盖已有导出；</li>
 *   <li>只读操作：导出不会修改任何商品、订单或事件。</li>
 * </ul>
 */
public final class ExportService extends BaseService {

    /** 默认导出目录（相对当前工作目录）——产物只放在 build 下。 */
    public static final Path DEFAULT_EXPORT_DIRECTORY = Path.of("build", "export");

    private static final DateTimeFormatter FILE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(TimeText.ZONE);

    private static final String[] HEADERS = {
            "订单ID", "状态", "买家ID", "买家", "卖家ID", "卖家", "商品ID",
            "商品标题", "快照价格", "快照成色", "缺陷声明", "交接地点", "内容版本",
            "创建时间", "预约截止", "取消原因", "取消说明"
    };

    ExportService(DataStore store, Clock clock) {
        super(store, clock);
    }

    /** 导出到默认目录 {@link #DEFAULT_EXPORT_DIRECTORY}。 */
    public ExportResult exportOrders(AuthenticatedSession session) {
        return exportOrders(session, DEFAULT_EXPORT_DIRECTORY);
    }

    /**
     * 导出订单到指定目录。
     *
     * @throws AuthorizationException 未登录
     * @throws ExportException        目录不可写等环境问题
     */
    public ExportResult exportOrders(AuthenticatedSession session, Path directory) {
        User actor = requireActor(session);
        boolean administrator = actor.hasCapability(Capability.ADMIN);
        List<Order> orders = new ArrayList<>(administrator
                ? store.orders().findAll()
                : store.orders().findAllBy(order -> order.buyerId().equals(actor.id())
                || order.sellerId().equals(actor.id())));
        orders.sort(Comparator.comparing(Order::id));

        List<String> lines = new ArrayList<>();
        lines.add(String.join(",", HEADERS));
        for (Order order : orders) {
            lines.add(toRow(order));
        }
        Path target = writeCsv(directory, "orders-" + FILE_STAMP.format(now()), lines);
        return new ExportResult(target.toAbsolutePath().toString(), orders.size(),
                administrator ? "全部订单" : "本人参与的订单");
    }

    private String toRow(Order order) {
        String[] cells = {
                order.id(),
                order.status().label(),
                order.buyerId(),
                displayNameOf(order.buyerId()),
                order.sellerId(),
                displayNameOf(order.sellerId()),
                order.listingId(),
                order.snapshot().title(),
                MoneyRules.format(order.snapshot().price()),
                order.snapshot().condition().label(),
                order.snapshot().defectDisclosure(),
                order.snapshot().pickupPoint(),
                String.valueOf(order.snapshot().listingVersion()),
                TimeText.format(order.createdAt()),
                TimeText.format(order.expireAt()),
                order.cancelReason().map(reason -> reason.label()).orElse("—"),
                order.cancelDetail()
        };
        List<String> escaped = new ArrayList<>(cells.length);
        for (String cell : cells) {
            escaped.add(escape(cell));
        }
        return String.join(",", escaped);
    }

    /**
     * CSV 转义：先将可能被表格软件解释为公式的字段加单引号，再处理分隔符。
     * 双引号只保证 CSV 结构，不能阻止公式执行；文本前缀仅写入导出文件，不改动快照。
     */
    private static String escape(String value) {
        String text = value == null ? "" : value;
        if (couldBeFormula(text)) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    private static boolean couldBeFormula(String text) {
        for (int index = 0; index < text.length(); index++) {
            char first = text.charAt(index);
            // 对行首控制符也作文本保护，避免表格软件先移除它们再解释后面的内容。
            if (first == '\t' || first == '\r' || first == '\n') {
                return true;
            }
            if (Character.isWhitespace(first) || Character.isSpaceChar(first) || first == '\uFEFF') {
                continue;
            }
            return first == '=' || first == '+' || first == '-' || first == '@';
        }
        return false;
    }

    private Path writeCsv(Path directory, String baseName, List<String> lines) {
        Path target = directory.resolve(baseName + ".csv");
        Path temporary = null;
        try {
            Path parent = target.toAbsolutePath().getParent();
            Files.createDirectories(parent);
            temporary = Files.createTempFile(parent, ".orders-", ".tmp");
            StringBuilder content = new StringBuilder("\uFEFF");
            for (String line : lines) {
                content.append(line).append("\r\n");
            }
            Files.writeString(temporary, content.toString(), StandardCharsets.UTF_8);
            for (long suffix = 0; ; suffix++) {
                target = parent.resolve(baseName + (suffix == 0 ? "" : "-" + suffix) + ".csv");
                try {
                    // 不使用 REPLACE_EXISTING：即使名字碰撞，也保留此前导出的内容。
                    return Files.move(temporary, target);
                } catch (FileAlreadyExistsException collision) {
                    // 固定时钟、同秒连续导出或已有同名文件时，尝试下一序号。
                }
            }
        } catch (IOException | SecurityException error) {
            ExportException failure = new ExportException("导出失败，无法写入文件 "
                    + target + "：" + error.getMessage());
            failure.initCause(error);
            throw failure;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | SecurityException ignored) {
                    // 清理失败不能覆盖原始导出失败原因，也不能把失败报告成成功。
                }
            }
        }
    }
}
