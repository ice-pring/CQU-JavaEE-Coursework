package atm;

import atm.domain.Money;
import atm.ui.AtmPanel;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;

/** 操作真实 Swing 组件，截图来自组件 printAll，不是另绘的界面效果图。 */
public final class UiEvidence {
    private static AtmPanel panel;
    private static final List<String> checks = new ArrayList<>();
    private static void edt(Runnable task) throws Exception { SwingUtilities.invokeAndWait(task); }
    private static Component find(Container root, String name) {
        for (Component c : root.getComponents()) {
            if (name.equals(c.getName())) return c;
            if (c instanceof Container container) { Component result = find(container, name); if (result != null) return result; }
        }
        return null;
    }
    private static void type(String name, String text) throws Exception {
        edt(() -> ((JTextField) find(panel, name)).setText(text));
    }
    private static void click(String name) throws Exception {
        edt(() -> ((AbstractButton) find(panel, name)).doClick());
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (panel.isBusy()) {
            if (System.nanoTime() > deadline) throw new AssertionError("SwingWorker timeout");
            Thread.sleep(20);
        }
        edt(() -> { });
    }
    private static void layout(Container root) {
        root.invalidate(); root.doLayout(); for (Component c : root.getComponents()) if (c instanceof Container p) layout(p);
    }
    private static void shot(String name) throws Exception {
        edt(() -> {
            panel.setSize(1100, 840); layout(panel);
            BufferedImage image = new BufferedImage(1100, 840, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics(); panel.printAll(g); g.dispose();
            try { ImageIO.write(image, "png", Path.of("docs/images/" + name + ".png").toFile()); }
            catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        });
    }
    private static void pass(String id, String text) { checks.add("| " + id + " | " + text + " | PASS |"); System.out.println("PASS " + id + " " + text); }
    public static void main(String[] args) throws Exception {
        Files.createDirectories(Path.of("docs/images"));
        try (TestSuite.Fixture f = new TestSuite.Fixture()) {
            edt(() -> { panel = new AtmPanel(f.atm, false); panel.setSize(1100, 840); layout(panel); });
            shot("01-login"); type("login.number", "12345"); type("login.pin", "54321"); click("login.submit");
            TestSuite.equal(ATM.SessionState.AUTHENTICATED, f.atm.state());
            edt(() -> TestSuite.equal(0, ((JPasswordField) find(panel, "login.pin")).getPassword().length));
            pass("G01", "图形界面登录并清除密码框"); shot("02-overview");
            click("nav.withdraw"); click("withdraw.100"); TestSuite.equal(Money.yuan("900"), f.bank.getAccountView("12345").availableBalance());
            pass("G02", "取款按钮执行共用业务服务"); shot("03-withdrawal");
            click("withdraw.cancel"); TestSuite.equal(1, f.bank.history("12345").size()); pass("G03", "取消取款不写流水");
            click("nav.deposit"); type("deposit.amount", "300"); click("deposit.submit");
            TestSuite.equal(Money.yuan("1100"), f.bank.getAccountView("12345").totalBalance()); pass("G04", "未勾选信封取消存款");
            type("deposit.amount", "300"); edt(() -> ((JCheckBox) find(panel, "deposit.envelope")).setSelected(true)); shot("04-deposit-form");
            click("deposit.submit"); TestSuite.equal(Money.yuan("1400"), f.bank.getAccountView("12345").totalBalance());
            TestSuite.equal(Money.yuan("900"), f.bank.getAccountView("12345").availableBalance()); pass("G05", "图形存款保持待审核状态"); shot("05-deposit-result");
            click("nav.transfer"); type("transfer.target", "67890"); type("transfer.amount", "100.50"); click("transfer.submit");
            TestSuite.equal(Money.yuan("799.50"), f.bank.getAccountView("12345").availableBalance()); pass("G06", "图形转账精确到分"); shot("06-transfer-result");
            click("nav.history"); edt(() -> TestSuite.check(((JTextArea) find(panel, "receipt")).getText().contains("转出"), "history missing transfer"));
            pass("G07", "流水视图显示真实提交记录"); shot("07-history"); click("nav.pin"); shot("08-change-pin");
            type("pin.old", "54321"); type("pin.new", "13579"); type("pin.confirm", "12345"); click("pin.submit");
            TestSuite.equal(ATM.SessionState.AUTHENTICATED, f.atm.state()); TestSuite.equal(3, f.bank.history("12345").size());
            pass("G08", "两次新密码不一致时阻止提交");
            type("pin.old", "54321"); type("pin.new", "13579"); type("pin.confirm", "13579"); click("pin.submit");
            TestSuite.equal(ATM.SessionState.LOGGED_OUT, f.atm.state()); pass("G09", "成功改密返回登录页");
            type("login.number", "12345"); type("login.pin", "13579"); click("login.submit"); click("logout");
            TestSuite.equal(ATM.SessionState.LOGGED_OUT, f.atm.state());
            edt(() -> TestSuite.equal("", ((JTextArea) find(panel, "receipt")).getText())); pass("G10", "新密码登录及退卡清除凭条");
            edt(panel::stop);
        }
        Files.writeString(Path.of("docs/ui-test-results.md"), "# Swing 组件验收\n\n10 / 10 通过。使用 headless EDT 和真实 SwingWorker。截图由 Swing 组件直接绘制。\n\n"
                + "| 编号 | 验证内容 | 结果 |\n| --- | --- | --- |\n" + String.join("\n", checks) + "\n", StandardCharsets.UTF_8);
    }
}
