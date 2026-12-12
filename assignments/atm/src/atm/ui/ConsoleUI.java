package atm.ui;

import atm.ATM;
import atm.domain.Money;
import atm.hardware.Keypad;
import atm.hardware.Screen;
import atm.service.BankDatabase;
import atm.service.BusinessException;
import atm.transaction.TransactionRequest;
import java.util.Arrays;

public final class ConsoleUI {
    private final ATM atm;
    private final Screen screen;
    private final Keypad keypad;
    public ConsoleUI(ATM atm, Screen screen, Keypad keypad) {
        this.atm = atm; this.screen = screen; this.keypad = keypad;
    }
    private String ask(String prompt) { screen.displayMessage(prompt); return keypad.getInput(); }
    private char[] pin(String prompt) { screen.displayMessage(prompt); return keypad.getPin(); }
    public void run() {
        screen.displayMessageLine("ATM 自助银行 · Java 课程案例\n演示账号 12345 / 54321，67890 / 98765");
        try {
            while (true) {
                if (atm.state() != ATM.SessionState.AUTHENTICATED) {
                    String number = ask("请输入五位账号（q 退出程序）：");
                    if (number.equalsIgnoreCase("q")) break;
                    try { screen.displayAccount(atm.login(number, pin("请输入五位密码："))); }
                    catch (BusinessException e) { error(e); continue; }
                }
                screen.displayMessageLine("\n主菜单  1 余额  2 取款  3 存款  4 转账  5 流水  6 改密  7 退卡  0 退出程序");
                try {
                    String choice = ask("请选择：");
                    TransactionRequest request;
                    switch (choice) {
                        case "0" -> { atm.logout(); screen.displayMessageLine("感谢使用，再见"); return; }
                        case "7" -> { atm.logout(); screen.displayMessageLine("已退卡，会话结束"); continue; }
                        case "1" -> request = TransactionRequest.of(TransactionRequest.Type.BALANCE);
                        case "2" -> {
                            screen.displayMessageLine("取款菜单：1 ¥100  2 ¥200  3 ¥500  4 ¥1000  5 ¥2000  6 取消");
                            Money amount = switch (ask("请选择取款金额：")) {
                                case "1" -> Money.yuan("100"); case "2" -> Money.yuan("200");
                                case "3" -> Money.yuan("500"); case "4" -> Money.yuan("1000");
                                case "5" -> Money.yuan("2000"); case "6" -> Money.ZERO;
                                default -> throw new IllegalArgumentException("无效取款菜单选项");
                            };
                            request = TransactionRequest.amount(TransactionRequest.Type.WITHDRAWAL, amount);
                        }
                        case "3" -> {
                            Money amount = Money.yuan(ask("存款金额（0 取消，最高 20000 元）："));
                            boolean envelope = amount.isPositive() && confirmEnvelope();
                            request = TransactionRequest.deposit(amount, envelope);
                        }
                        case "4" -> {
                            String target = ask("收款账号（q 取消）：");
                            if (target.equalsIgnoreCase("q")) { screen.displayMessageLine("交易已取消"); continue; }
                            request = TransactionRequest.transfer(target, Money.yuan(ask("转账金额（0 取消，最高 20000 元）：")));
                        }
                        case "5" -> request = TransactionRequest.of(TransactionRequest.Type.HISTORY);
                        case "6" -> {
                            char[] oldPin = pin("旧密码："), newPin = pin("新密码（五位数字）："), confirm = pin("再次输入新密码：");
                            try {
                                if (!Arrays.equals(newPin, confirm)) throw new IllegalArgumentException("两次新密码不一致");
                                request = TransactionRequest.changePin(oldPin, newPin);
                            } finally { Arrays.fill(oldPin, '\0'); Arrays.fill(newPin, '\0'); Arrays.fill(confirm, '\0'); }
                        }
                        default -> throw new IllegalArgumentException("无效菜单选项，请重新选择");
                    }
                    screen.displayResult(atm.execute(request));
                } catch (BusinessException e) { error(e); }
                catch (IllegalArgumentException e) { screen.displayMessageLine("输入错误：" + e.getMessage()); }
            }
        } catch (Keypad.InputEnded e) { screen.displayMessageLine("输入结束，会话已关闭"); }
        finally { atm.logout(); }
    }
    private boolean confirmEnvelope() {
        String answer = ask("是否已投入存款信封？1 是 / 0 取消：");
        if (!answer.equals("1") && !answer.equals("0")) throw new IllegalArgumentException("请输入 1 或 0");
        return answer.equals("1");
    }
    private void error(BusinessException e) { screen.displayMessageLine("[" + e.code() + "] " + e.getMessage()); }
    public void maintenance(BankDatabase bank) {
        screen.displayMessageLine("后台存款审核 · 教学密码 24680\n请先关闭使用同一数据目录的客户界面");
        char[] adminPin = null;
        try {
            adminPin = pin("后台密码：");
            BankDatabase.MaintenanceToken token = bank.authenticateAdministrator(adminPin);
            while (true) {
                for (var d : bank.pendingDeposits(token)) screen.displayMessageLine(d.id() + " 账号 " + d.accountNumber() + " ¥" + d.amount());
                String id = ask("输入待审核编号（q 退出）：");
                if (id.equalsIgnoreCase("q")) return;
                try { screen.displayMessageLine("审核成功，流水编号 " + bank.approveDeposit(id, token)); }
                catch (BusinessException e) { error(e); }
            }
        } catch (BusinessException e) { error(e); }
        catch (Keypad.InputEnded e) { screen.displayMessageLine("输入结束"); }
        finally { if (adminPin != null) Arrays.fill(adminPin, '\0'); }
    }
}
