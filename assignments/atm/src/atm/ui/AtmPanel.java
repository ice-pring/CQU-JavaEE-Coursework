package atm.ui;

import atm.ATM;
import atm.domain.AccountView;
import atm.domain.Money;
import atm.hardware.Screen;
import atm.service.BusinessException;
import atm.transaction.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

/** Swing 视图。认证与文件 IO 在 SwingWorker 执行，界面更新在 EDT。 */
public final class AtmPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final Color NAVY = new Color(19, 43, 67), BLUE = new Color(32, 98, 171), BG = new Color(242, 246, 250);
    private final ATM atm;
    private final CardLayout screens = new CardLayout(), forms = new CardLayout();
    private final JPanel body = new JPanel(screens), formBody = new JPanel(forms);
    private final JLabel status = new JLabel("欢迎使用，请输入账号和密码");
    private final JLabel available = value("¥ --"), total = value("¥ --"), pending = value("¥ --");
    private final JLabel accountLabel = label(" ", 14, NAVY), daily = label(" ", 13, Color.GRAY);
    private final JTextArea receipt = new JTextArea();
    private final JTextField number = text("login.number"), depositAmount = text("deposit.amount");
    private final JTextField target = text("transfer.target"), transferAmount = text("transfer.amount");
    private final JPasswordField password = password("login.pin"), oldPin = password("pin.old");
    private final JPasswordField newPin = password("pin.new"), confirmPin = password("pin.confirm");
    private final JCheckBox envelope = new JCheckBox("已将存款信封投入存款槽");
    private final Timer timer;
    private volatile boolean busy;

    public AtmPanel(ATM atm, boolean startTimer) {
        this.atm = atm; setName("atm.panel"); setLayout(new BorderLayout());
        setPreferredSize(new Dimension(1100, 840));
        body.add(loginPanel(), "login"); body.add(customerPanel(), "customer"); add(body, BorderLayout.CENTER);
        status.setBorder(new EmptyBorder(14, 24, 14, 24)); status.setFont(new Font("Microsoft YaHei", Font.PLAIN, 14));
        status.setOpaque(true); status.setBackground(Color.WHITE); add(status, BorderLayout.SOUTH);
        timer = new Timer(1000, e -> {
            if (!busy && atm.state() == ATM.SessionState.EXPIRED) showLogin("会话已超时，请重新登录");
        });
        if (startTimer) timer.start();
    }
    private JPanel loginPanel() {
        JPanel root = new JPanel(new GridBagLayout()); root.setBackground(BG);
        JPanel box = vertical(); box.setBackground(Color.WHITE); box.setBorder(new EmptyBorder(35, 45, 35, 45));
        box.setPreferredSize(new Dimension(470, 495));
        box.add(label("ATM 自助银行", 30, NAVY)); box.add(gap(12));
        box.add(label("查询余额、现金交易与账户服务", 14, Color.DARK_GRAY)); box.add(gap(28));
        field(box, "五位账号", number); field(box, "五位密码", password);
        box.add(gap(10)); box.add(button("登录", "login.submit", () -> {
            char[] pin = password.getPassword(); password.setText(""); String n = number.getText().trim();
            task(() -> new TransactionResult(false, "登录成功", atm.login(n, pin), "", List.of()));
        }));
        box.add(gap(25)); box.add(label("课堂演示账户", 13, Color.DARK_GRAY));
        box.add(label("12345 / 54321    67890 / 98765", 13, Color.GRAY)); box.add(gap(9));
        box.add(label("连续三次密码错误锁定五分钟", 12, Color.GRAY)); root.add(box); return root;
    }
    private JPanel customerPanel() {
        JPanel root = new JPanel(new BorderLayout()); root.setBackground(BG);
        JPanel nav = vertical(); nav.setBackground(NAVY); nav.setBorder(new EmptyBorder(28, 20, 28, 20));
        nav.setPreferredSize(new Dimension(190, 600)); nav.add(label("ATM", 34, Color.WHITE));
        nav.add(label("自助银行", 16, Color.WHITE)); nav.add(gap(28));
        for (String[] item : new String[][]{{"账户总览", "overview"}, {"现金取款", "withdraw"},
                {"信封存款", "deposit"}, {"账户转账", "transfer"}, {"交易流水", "history"}, {"修改密码", "pin"}}) {
            JButton b = button(item[0], "nav." + item[1], () -> {
                forms.show(formBody, item[1]);
                if (item[1].equals("overview")) submit(TransactionRequest.of(TransactionRequest.Type.BALANCE));
                if (item[1].equals("history")) submit(TransactionRequest.of(TransactionRequest.Type.HISTORY));
            });
            b.setBackground(new Color(39, 68, 96)); nav.add(b); nav.add(gap(12));
        }
        nav.add(Box.createVerticalGlue());
        nav.add(button("退卡结束会话", "logout", () -> { atm.logout(); showLogin("已退卡，会话结束"); }));
        root.add(nav, BorderLayout.WEST);
        JPanel main = new JPanel(new BorderLayout(0, 16)); main.setBackground(BG);
        main.setBorder(new EmptyBorder(24, 26, 18, 26));
        JPanel top = vertical(); top.setOpaque(false); top.add(label("账户服务", 25, NAVY));
        top.add(gap(7)); top.add(accountLabel); top.add(gap(18));
        JPanel balances = new JPanel(new GridLayout(1, 3, 16, 0)); balances.setOpaque(false);
        balances.add(balanceCard("可用余额", available)); balances.add(balanceCard("总余额", total));
        balances.add(balanceCard("待审核存款", pending)); top.add(balances); top.add(gap(12)); top.add(daily);
        main.add(top, BorderLayout.NORTH); formBody.setOpaque(false); buildForms(); main.add(formBody, BorderLayout.CENTER);
        receipt.setEditable(false); receipt.setName("receipt"); receipt.setLineWrap(true); receipt.setWrapStyleWord(true);
        receipt.setFont(new Font("Microsoft YaHei", Font.PLAIN, 13)); receipt.setBorder(new EmptyBorder(12, 14, 12, 14));
        JScrollPane scroll = new JScrollPane(receipt); scroll.setPreferredSize(new Dimension(700, 140));
        main.add(scroll, BorderLayout.SOUTH); root.add(main, BorderLayout.CENTER); return root;
    }
    private void buildForms() {
        JPanel overview = form("使用说明");
        overview.add(label("选择左侧服务办理交易，成功后生成电子凭条。", 15, Color.DARK_GRAY)); overview.add(gap(15));
        overview.add(label("信封存款先增加总余额，后台审核后转为可用余额。", 14, Color.DARK_GRAY)); overview.add(gap(14));
        overview.add(label("支持 100 元钞票，当日累计取款限额 5000 元。", 14, Color.DARK_GRAY)); formBody.add(overview, "overview");
        JPanel withdraw = form("现金取款"); withdraw.add(label("请选择金额，交易前会检查余额与钞箱", 14, Color.GRAY)); withdraw.add(gap(18));
        JPanel choices = new JPanel(new GridLayout(2, 3, 12, 12)); choices.setOpaque(false); choices.setAlignmentX(0);
        for (String amount : new String[]{"100", "200", "500", "1000", "2000"})
            choices.add(button("¥ " + amount, "withdraw." + amount,
                    () -> submit(TransactionRequest.amount(TransactionRequest.Type.WITHDRAWAL, Money.yuan(amount)))));
        choices.add(button("取消取款", "withdraw.cancel",
                () -> submit(TransactionRequest.amount(TransactionRequest.Type.WITHDRAWAL, Money.ZERO))));
        choices.setMaximumSize(new Dimension(700, 118)); withdraw.add(choices); formBody.add(withdraw, "withdraw");
        JPanel deposit = form("信封存款"); field(deposit, "存款金额，最高 20000 元", depositAmount);
        envelope.setName("deposit.envelope"); envelope.setOpaque(false); envelope.setAlignmentX(0); deposit.add(envelope); deposit.add(gap(16));
        deposit.add(button("提交存款", "deposit.submit", () -> parseAndSubmit(() ->
                TransactionRequest.deposit(Money.yuan(depositAmount.getText()), envelope.isSelected())))); formBody.add(deposit, "deposit");
        JPanel transfer = form("账户转账"); field(transfer, "收款账号", target);
        field(transfer, "转账金额，最高 20000 元，输入 0 取消", transferAmount);
        transfer.add(button("确认转账", "transfer.submit", () -> parseAndSubmit(() ->
                TransactionRequest.transfer(target.getText().trim(), Money.yuan(transferAmount.getText()))))); formBody.add(transfer, "transfer");
        JPanel history = form("交易流水"); history.add(label("凭条区域显示当前账户的交易记录，最近交易在前。", 14, Color.DARK_GRAY)); history.add(gap(20));
        history.add(button("刷新流水", "history.refresh", () -> submit(TransactionRequest.of(TransactionRequest.Type.HISTORY)))); formBody.add(history, "history");
        JPanel pin = form("修改密码"); field(pin, "旧密码", oldPin); field(pin, "新密码，五位数字", newPin); field(pin, "再次输入新密码", confirmPin);
        pin.add(button("修改并重新登录", "pin.submit", () -> {
            char[] old = oldPin.getPassword(), next = newPin.getPassword(), confirm = confirmPin.getPassword();
            oldPin.setText(""); newPin.setText(""); confirmPin.setText("");
            try {
                if (!Arrays.equals(next, confirm)) throw new IllegalArgumentException("两次新密码不一致");
                submit(TransactionRequest.changePin(old, next));
            } catch (IllegalArgumentException e) { status(e.getMessage(), true); }
            finally { Arrays.fill(old, '\0'); Arrays.fill(next, '\0'); Arrays.fill(confirm, '\0'); }
        })); formBody.add(pin, "pin");
    }
    private void parseAndSubmit(Supplier<TransactionRequest> supplier) {
        try { submit(supplier.get()); } catch (IllegalArgumentException e) { status(e.getMessage(), true); }
    }
    private void submit(TransactionRequest request) { task(() -> atm.execute(request)); }
    private void task(Supplier<TransactionResult> work) {
        if (busy) return;
        busy = true; enable(body, false); status("正在处理，请稍候", false);
        new SwingWorker<TransactionResult, Void>() {
            @Override protected TransactionResult doInBackground() { return work.get(); }
            @Override protected void done() {
                busy = false; enable(body, true); receipt.setEditable(false);
                try {
                    TransactionResult result = get(); render(result);
                    if (atm.state() == ATM.SessionState.AUTHENTICATED) screens.show(body, "customer"); else showLogin(result.message());
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); status("操作中断", true); }
                catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    String message = cause instanceof BusinessException b ? "[" + b.code() + "] " + b.getMessage() : "处理失败：" + cause.getMessage();
                    status(message, true); if (atm.state() != ATM.SessionState.AUTHENTICATED) showLogin(message);
                }
            }
        }.execute();
    }
    private void render(TransactionResult result) {
        AccountView a = result.account(); available.setText("¥ " + a.availableBalance()); total.setText("¥ " + a.totalBalance()); pending.setText("¥ " + a.pendingBalance());
        accountLabel.setText("当前账号 " + a.maskedNumber()); daily.setText("今日取款 ¥" + a.dailyWithdrawn() + " / ¥" + a.dailyLimit());
        DateTimeFormatter time = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"));
        StringBuilder text = new StringBuilder(result.message());
        if (!result.receiptId().isEmpty()) text.append("\n凭条编号：").append(result.receiptId());
        for (var e : result.history()) text.append("\n").append(time.format(e.occurredAt())).append("  ").append(Screen.kind(e.kind()))
                .append("  ¥").append(e.amount()).append("  可用 ¥").append(e.availableAfter()).append("  总额 ¥").append(e.totalAfter());
        if (result.message().contains("流水") && result.history().isEmpty()) text.append("\n暂无交易流水");
        receipt.setText(text.toString()); receipt.setCaretPosition(0); status(result.message(), false);
        if (result.message().startsWith("登录")) forms.show(formBody, "overview");
        clearForms();
    }
    private void clearForms() { depositAmount.setText(""); envelope.setSelected(false); transferAmount.setText(""); target.setText(""); }
    private void showLogin(String message) {
        screens.show(body, "login"); forms.show(formBody, "overview"); password.setText(""); oldPin.setText(""); newPin.setText(""); confirmPin.setText(""); clearForms();
        receipt.setText(""); available.setText("¥ --"); total.setText("¥ --"); pending.setText("¥ --");
        status(message, message.contains("失败") || message.contains("错误") || message.contains("超时"));
    }
    private void status(String text, boolean error) { status.setText(text); status.setForeground(error ? new Color(162, 46, 42) : NAVY); }
    private static void enable(Container root, boolean enabled) {
        for (Component child : root.getComponents()) { child.setEnabled(enabled); if (child instanceof Container c) enable(c, enabled); }
    }
    public boolean isBusy() { return busy; }
    public String statusText() { return status.getText(); }
    public void stop() { timer.stop(); atm.logout(); }
    private static JPanel vertical() { JPanel p = new JPanel(); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS)); p.setAlignmentX(0); return p; }
    private static Component gap(int h) { return Box.createVerticalStrut(h); }
    private static JLabel label(String text, int size, Color color) {
        JLabel l = new JLabel(text); l.setFont(new Font("Microsoft YaHei", Font.PLAIN, size)); l.setForeground(color); l.setAlignmentX(0);
        l.setMaximumSize(new Dimension(Integer.MAX_VALUE, size + 10)); return l;
    }
    private static JLabel value(String text) { return label(text, 25, BLUE); }
    private static JTextField text(String name) {
        JTextField f = new JTextField(); setupField(f, name); return f;
    }
    private static JPasswordField password(String name) { JPasswordField f = new JPasswordField(); setupField(f, name); return f; }
    private static void setupField(JTextField f, String name) {
        f.setName(name); f.setFont(new Font("Microsoft YaHei", Font.PLAIN, 16)); f.setAlignmentX(0);
        f.setMaximumSize(new Dimension(500, 36)); f.setPreferredSize(new Dimension(260, 36));
    }
    private static JButton button(String text, String name, Runnable action) {
        JButton b = new JButton(text); b.setName(name); b.setFont(new Font("Microsoft YaHei", Font.PLAIN, 14)); b.setAlignmentX(0);
        b.setBackground(BLUE); b.setForeground(Color.WHITE); b.setFocusPainted(false);
        b.setMaximumSize(new Dimension(500, 42)); b.setPreferredSize(new Dimension(150, 42)); b.addActionListener(e -> action.run()); return b;
    }
    private static void field(JPanel p, String title, JComponent f) { p.add(label(title, 13, Color.DARK_GRAY)); p.add(gap(6)); p.add(f); p.add(gap(12)); }
    private static JPanel form(String title) {
        JPanel p = vertical(); p.setBackground(Color.WHITE); p.setBorder(new EmptyBorder(18, 20, 18, 20)); p.add(label(title, 20, NAVY)); p.add(gap(15)); return p;
    }
    private static JPanel balanceCard(String title, JLabel v) {
        JPanel p = vertical(); p.setBackground(Color.WHITE); p.setBorder(new EmptyBorder(17, 17, 17, 17)); p.add(label(title, 13, Color.GRAY)); p.add(gap(12)); p.add(v); return p;
    }
}
