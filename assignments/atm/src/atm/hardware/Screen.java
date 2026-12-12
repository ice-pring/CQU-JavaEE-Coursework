package atm.hardware;

import atm.domain.AccountView;
import atm.domain.LedgerEntry;
import atm.transaction.TransactionResult;
import java.io.PrintWriter;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** 控制台屏幕适配器，业务类返回结果而不直接打印。 */
public final class Screen {
    private final PrintWriter out;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Shanghai"));
    public Screen(PrintWriter out) { this.out = out; }
    public void displayMessage(String text) { out.print(text); out.flush(); }
    public void displayMessageLine(String text) { out.println(text); out.flush(); }
    public void displayAccount(AccountView a) {
        displayMessageLine("账号 " + a.maskedNumber() + "  可用余额 ¥" + a.availableBalance()
                + "  总余额 ¥" + a.totalBalance() + "  待审核 ¥" + a.pendingBalance());
        displayMessageLine("今日取款 ¥" + a.dailyWithdrawn() + " / ¥" + a.dailyLimit());
    }
    public void displayResult(TransactionResult r) {
        displayMessageLine(r.message());
        if (!r.receiptId().isEmpty()) displayMessageLine("凭条编号：" + r.receiptId());
        displayAccount(r.account());
        for (LedgerEntry e : r.history()) displayMessageLine(TIME.format(e.occurredAt()) + " " + kind(e.kind())
                + " " + e.amount() + " 可用 ¥" + e.availableAfter() + " 总额 ¥" + e.totalAfter());
        if (r.message().contains("流水") && r.history().isEmpty()) displayMessageLine("暂无交易流水");
    }
    public static String kind(LedgerEntry.Kind kind) {
        return switch (kind) {
            case WITHDRAWAL -> "取款"; case DEPOSIT_PENDING -> "存款待审核";
            case DEPOSIT_SETTLED -> "存款审核"; case TRANSFER_OUT -> "转出";
            case TRANSFER_IN -> "转入"; case PIN_CHANGED -> "修改密码";
        };
    }
}
