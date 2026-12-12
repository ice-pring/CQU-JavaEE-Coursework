package atm;

import atm.hardware.*;
import atm.persistence.*;
import atm.security.Pbkdf2PinHasher;
import atm.service.*;
import atm.transaction.TransactionFactory;
import atm.ui.*;
import javax.swing.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;

public final class ATMMain {
    private ATMMain() { }
    public static void main(String[] args) throws Exception {
        String mode = "gui"; boolean memory = false; Path data = Path.of("data");
        for (int i = 0; i < args.length; i++) switch (args[i]) {
            case "--cli" -> mode = "cli"; case "--gui" -> mode = "gui"; case "--maintenance" -> mode = "maintenance";
            case "--memory" -> memory = true;
            case "--data" -> { if (++i >= args.length) throw new IllegalArgumentException("--data 需要目录参数"); data = Path.of(args[i]); }
            case "--help" -> { System.out.println("ATM: --gui | --cli | --maintenance [--memory] [--data directory]"); return; }
            default -> throw new IllegalArgumentException("未知参数：" + args[i]);
        }
        Clock clock = Clock.system(ZoneId.of("Asia/Shanghai"));
        StateStore store = memory ? new InMemoryStateStore() : new FileStateStore(data);
        BankDatabase bank;
        try { bank = new BankDatabase(store, new Pbkdf2PinHasher(), clock, new StandardWithdrawalPolicy()); }
        catch (Exception e) { store.close(); throw e; }
        ATM atm = new ATM(bank, new TransactionFactory(bank, new CashDispenser(), new DepositSlot()), clock, Duration.ofMinutes(5));
        if (mode.equals("gui")) SwingUtilities.invokeLater(() -> {
            UIManager.put("Label.font", new java.awt.Font("Microsoft YaHei", java.awt.Font.PLAIN, 14));
            JFrame frame = new JFrame("ATM 自助银行 · 继承与多态案例"); AtmPanel panel = new AtmPanel(atm, true); frame.setContentPane(panel);
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent event) {
                    if (panel.isBusy()) return; // 当前交易完成后才能关闭和释放目录锁。
                    panel.stop(); try { bank.close(); } catch (IOException e) { System.err.println(e.getMessage()); } frame.dispose();
                }
            });
            frame.pack(); frame.setMinimumSize(new java.awt.Dimension(1080, 820)); frame.setLocationRelativeTo(null); frame.setVisible(true);
        });
        else try (bank) {
            ConsoleUI console = new ConsoleUI(atm, new Screen(new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), true)), new Keypad(System.in));
            if (mode.equals("maintenance")) console.maintenance(bank); else console.run();
        }
    }
}
