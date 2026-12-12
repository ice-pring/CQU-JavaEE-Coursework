package atm;

import atm.domain.*;
import atm.hardware.*;
import atm.persistence.*;
import atm.security.Pbkdf2PinHasher;
import atm.service.*;
import atm.transaction.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** 无第三方依赖的验收测试。断言独立于 Java -ea 开关，失败使进程返回非零。 */
public final class TestSuite {
    @FunctionalInterface interface Test { void run() throws Exception; }
    private static final List<String[]> results = new ArrayList<>();
    private static int failed;
    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-10-13T02:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneId.of("Asia/Shanghai"); }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
    static final class FaultStore extends InMemoryStateStore {
        boolean failNext; int saves;
        @Override public void save(BankState state) throws IOException {
            if (failNext) { failNext = false; throw new IOException("injected disk error"); }
            super.save(state); saves++;
        }
    }
    static final class Fixture implements AutoCloseable {
        final MutableClock clock = new MutableClock();
        final FaultStore store = new FaultStore();
        final CashDispenser dispenser = new CashDispenser();
        final BankDatabase bank;
        final ATM atm;
        Fixture() throws IOException { this(null); }
        Fixture(BankState seed) throws IOException {
            if (seed != null) store.save(seed);
            bank = new BankDatabase(store, new Pbkdf2PinHasher(), clock, new StandardWithdrawalPolicy());
            atm = controller(bank, dispenser, clock);
        }
        void login() { atm.login("12345", "54321".toCharArray()); }
        TransactionResult withdraw(String amount) { return atm.execute(TransactionRequest.amount(TransactionRequest.Type.WITHDRAWAL, Money.yuan(amount))); }
        @Override public void close() throws IOException { bank.close(); }
    }
    static ATM controller(BankDatabase bank, CashDispenser dispenser, Clock clock) {
        return new ATM(bank, new TransactionFactory(bank, dispenser, new DepositSlot()), clock, Duration.ofMinutes(5));
    }
    static BankState seed(String extra, int bills) {
        BankState state = BankState.demo(new Pbkdf2PinHasher());
        state.put(state.account("12345").credit(Money.yuan(extra), false)); state.cashBills(bills); return state;
    }
    static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    static void equal(Object expected, Object actual) { check(Objects.equals(expected, actual), "expected=" + expected + ", actual=" + actual); }
    static void error(String code, Runnable action) {
        try { action.run(); throw new AssertionError("expected " + code); }
        catch (BusinessException e) { equal(code, e.code()); }
    }
    static void invalid(Runnable action) {
        try { action.run(); throw new AssertionError("expected IllegalArgumentException"); }
        catch (IllegalArgumentException expected) { }
    }
    static void test(String id, String name, Test test) {
        long start = System.nanoTime(); String status = "PASS";
        try { test.run(); } catch (Throwable e) { status = "FAIL"; failed++; e.printStackTrace(); }
        String ms = "" + (System.nanoTime() - start) / 1_000_000;
        results.add(new String[]{id, name, status, ms}); System.out.println(status + " " + id + " " + name);
    }
    public static void main(String[] args) throws Exception {
        test("T01", "整数分精确计算", () -> equal(Money.yuan("0.30"), Money.yuan("0.10").plus(Money.yuan("0.20"))));
        test("T02", "拒绝负数科学计数及超过两位小数", () -> {
            for (String input : List.of("-1", "1e3", "NaN", "1.001", "", "10000001", "+1")) invalid(() -> Money.yuan(input));
        });
        test("T03", "五位账号认证与 PIN 数组清除", () -> { try (Fixture f = new Fixture()) {
            char[] pin = "54321".toCharArray(); equal(Money.yuan("1000"), f.atm.login("12345", pin).availableBalance());
            check(Arrays.equals(new char[5], pin), "PIN must be cleared");
        }});
        test("T04", "未知账号及错误密码统一拒绝", () -> { try (Fixture f = new Fixture()) {
            error("AUTH_FAILED", () -> f.atm.login("99999", "54321".toCharArray()));
            error("AUTH_FAILED", () -> f.atm.login("12345", "00000".toCharArray())); equal(ATM.SessionState.LOGGED_OUT, f.atm.state());
        }});
        test("T05", "连续三次失败锁定及到期恢复", () -> { try (Fixture f = new Fixture()) {
            for (int i = 0; i < 3; i++) error("AUTH_FAILED", () -> f.atm.login("12345", "00000".toCharArray()));
            error("AUTH_FAILED", f::login); f.clock.advance(Duration.ofMinutes(5)); f.login(); equal(ATM.SessionState.AUTHENTICATED, f.atm.state());
        }});
        test("T06", "成功登录清除失败计数", () -> { try (Fixture f = new Fixture()) {
            error("AUTH_FAILED", () -> f.atm.login("12345", "00000".toCharArray())); f.login();
            equal(0, f.store.load().orElseThrow().account("12345").getFailedAttempts());
        }});
        test("T07", "未登录及退卡后的交易拒绝", () -> { try (Fixture f = new Fixture()) {
            error("AUTH_REQUIRED", () -> f.withdraw("100")); f.login(); f.atm.logout(); error("AUTH_REQUIRED", () -> f.withdraw("100"));
        }});
        test("T08", "五分钟边界会话超时", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.clock.advance(Duration.ofMinutes(5)); error("SESSION_EXPIRED", () -> f.withdraw("100"));
            equal(Money.yuan("1000"), f.bank.getAccountView("12345").availableBalance());
        }});
        test("T09", "交易活动延长会话", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.clock.advance(Duration.ofMinutes(4)); f.atm.execute(TransactionRequest.of(TransactionRequest.Type.BALANCE));
            f.clock.advance(Duration.ofMinutes(4)); f.withdraw("100");
        }});
        test("T10", "余额查询不写快照及流水", () -> { try (Fixture f = new Fixture()) {
            f.login(); int saves = f.store.saves; var r = f.atm.execute(TransactionRequest.of(TransactionRequest.Type.BALANCE));
            equal(Money.yuan("200"), r.account().pendingBalance()); equal(saves, f.store.saves); equal(0, f.bank.history("12345").size());
        }});
        test("T11", "取款同时扣两个余额及钞箱", () -> { try (Fixture f = new Fixture()) {
            f.login(); var r = f.withdraw("200"); equal(Money.yuan("800"), r.account().availableBalance());
            equal(Money.yuan("1000"), r.account().totalBalance()); equal(498, f.bank.cashBills()); equal(1, f.bank.history("12345").size());
        }});
        test("T12", "取款只接受课堂菜单金额", () -> { try (Fixture f = new Fixture()) {
            f.login(); error("INVALID_WITHDRAWAL", () -> f.withdraw("150")); equal(500, f.bank.cashBills());
        }});
        test("T13", "余额检查先于钞箱检查", () -> { try (Fixture f = new Fixture(seed("0", 0))) {
            f.login(); error("INSUFFICIENT_BALANCE", () -> f.withdraw("2000")); equal(0, f.bank.history("12345").size());
        }});
        test("T14", "现金不足不扣账", () -> { try (Fixture f = new Fixture(seed("0", 0))) {
            f.login(); error("CASH_SHORTAGE", () -> f.withdraw("100")); equal(Money.yuan("1000"), f.bank.getAccountView("12345").availableBalance());
        }});
        test("T15", "取款取消不写流水", () -> { try (Fixture f = new Fixture()) {
            f.login(); check(f.withdraw("0").cancelled(), "cancelled"); equal(0, f.bank.history("12345").size());
        }});
        test("T16", "单日额度及跨日重置", () -> { try (Fixture f = new Fixture(seed("10000", 500))) {
            f.login(); f.withdraw("2000"); f.withdraw("2000"); f.withdraw("1000");
            error("DAILY_LIMIT", () -> f.withdraw("100")); f.clock.advance(Duration.ofDays(1)); f.login();
            equal(Money.yuan("100"), f.withdraw("100").account().dailyWithdrawn());
        }});
        test("T17", "模拟出钞故障完整回滚", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.dispenser.failNextDispense(); error("DISPENSER_FAILURE", () -> f.withdraw("100"));
            equal(Money.yuan("1000"), f.bank.getAccountView("12345").availableBalance()); equal(500, f.bank.cashBills()); equal(0, f.bank.history("12345").size());
            f.withdraw("100");
        }});
        test("T18", "存款只增加总余额", () -> { try (Fixture f = new Fixture()) {
            f.login(); var r = f.atm.execute(TransactionRequest.deposit(Money.yuan("100.50"), true));
            equal(Money.yuan("1000"), r.account().availableBalance()); equal(Money.yuan("1300.50"), r.account().totalBalance());
            equal(2, f.store.load().orElseThrow().pending().size());
        }});
        test("T19", "未收信封和零金额取消", () -> { try (Fixture f = new Fixture()) {
            f.login(); check(f.atm.execute(TransactionRequest.deposit(Money.yuan("500"), false)).cancelled(), "cancelled");
            check(f.atm.execute(TransactionRequest.deposit(Money.ZERO, true)).cancelled(), "cancelled"); equal(0, f.bank.history("12345").size());
        }});
        test("T20", "存款金额边界", () -> { try (Fixture f = new Fixture()) {
            f.login(); error("INVALID_AMOUNT", () -> f.bank.deposit("12345", Money.ZERO));
            error("INVALID_AMOUNT", () -> f.bank.deposit("12345", Money.yuan("20000.01")));
            f.atm.execute(TransactionRequest.deposit(Money.yuan("20000"), true));
        }});
        test("T21", "审核需要独立授权", () -> { try (Fixture f = new Fixture()) {
            error("ADMIN_REQUIRED", () -> f.bank.approveDeposit("DEMO-PENDING-001", null));
            error("AUTH_FAILED", () -> f.bank.authenticateAdministrator("00000".toCharArray()));
        }});
        test("T22", "审核只增加可用余额且禁止重复", () -> { try (Fixture f = new Fixture()) {
            var token = f.bank.authenticateAdministrator("24680".toCharArray()); f.bank.approveDeposit("DEMO-PENDING-001", token);
            equal(Money.yuan("1200"), f.bank.getAccountView("12345").availableBalance());
            equal(Money.yuan("1200"), f.bank.getAccountView("12345").totalBalance());
            error("DEPOSIT_NOT_FOUND", () -> f.bank.approveDeposit("DEMO-PENDING-001", token));
        }});
        test("T23", "后台令牌过期", () -> { try (Fixture f = new Fixture()) {
            var token = f.bank.authenticateAdministrator("24680".toCharArray()); f.clock.advance(Duration.ofMinutes(5));
            error("ADMIN_REQUIRED", () -> f.bank.pendingDeposits(token));
        }});
        test("T24", "转账守恒及两端共同编号", () -> { try (Fixture f = new Fixture()) {
            f.login(); var r = f.atm.execute(TransactionRequest.transfer("67890", Money.yuan("123.45")));
            equal(Money.yuan("876.55"), r.account().availableBalance()); equal(Money.yuan("2123.45"), f.bank.getAccountView("67890").availableBalance());
            equal(f.bank.history("12345").get(0).transactionId(), f.bank.history("67890").get(0).transactionId());
            equal(Money.ZERO, f.bank.history("12345").get(0).amount().plus(f.bank.history("67890").get(0).amount()));
        }});
        test("T25", "转账目标不存在及向自己转账", () -> { try (Fixture f = new Fixture()) {
            f.login(); error("ACCOUNT_NOT_FOUND", () -> f.atm.execute(TransactionRequest.transfer("99999", Money.yuan("100"))));
            error("SELF_TRANSFER", () -> f.atm.execute(TransactionRequest.transfer("12345", Money.yuan("100")))); equal(0, f.bank.history("12345").size());
        }});
        test("T26", "转账不足和取消不改两端", () -> { try (Fixture f = new Fixture()) {
            f.login(); error("INSUFFICIENT_BALANCE", () -> f.atm.execute(TransactionRequest.transfer("67890", Money.yuan("1000.01"))));
            check(f.atm.execute(TransactionRequest.transfer("67890", Money.ZERO)).cancelled(), "cancelled"); equal(Money.yuan("2000"), f.bank.getAccountView("67890").totalBalance());
        }});
        test("T27", "保存失败回滚取款和钞箱", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.store.failNext = true; error("STORAGE_FAILURE", () -> f.withdraw("100"));
            equal(Money.yuan("1000"), f.bank.getAccountView("12345").availableBalance()); equal(500, f.bank.cashBills());
            equal(0, f.store.load().orElseThrow().ledger().size());
        }});
        test("T28", "保存失败回滚转账双方", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.store.failNext = true; error("STORAGE_FAILURE", () -> f.atm.execute(TransactionRequest.transfer("67890", Money.yuan("100"))));
            equal(Money.yuan("1000"), f.bank.getAccountView("12345").availableBalance()); equal(Money.yuan("2000"), f.bank.getAccountView("67890").availableBalance());
        }});
        test("T29", "保存失败不增加待审核存款", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.store.failNext = true; error("STORAGE_FAILURE", () -> f.atm.execute(TransactionRequest.deposit(Money.yuan("100"), true)));
            equal(Money.yuan("1200"), f.bank.getAccountView("12345").totalBalance()); equal(1, f.store.load().orElseThrow().pending().size());
        }});
        test("T30", "改密后结束会话且新密码生效", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.atm.execute(TransactionRequest.changePin("54321".toCharArray(), "13579".toCharArray()));
            equal(ATM.SessionState.LOGGED_OUT, f.atm.state()); error("AUTH_FAILED", f::login);
            f.atm.login("12345", "13579".toCharArray()); equal(LedgerEntry.Kind.PIN_CHANGED, f.bank.history("12345").get(0).kind());
        }});
        test("T31", "错误旧密码结束会话", () -> { try (Fixture f = new Fixture()) {
            f.login(); error("AUTH_FAILED", () -> f.atm.execute(TransactionRequest.changePin("00000".toCharArray(), "13579".toCharArray())));
            equal(ATM.SessionState.LOGGED_OUT, f.atm.state()); f.login();
        }});
        test("T32", "无效和相同新密码不写改密流水", () -> { try (Fixture f = new Fixture()) {
            f.login(); error("INVALID_PIN", () -> f.atm.execute(TransactionRequest.changePin("54321".toCharArray(), "12a45".toCharArray())));
            error("SAME_PIN", () -> f.atm.execute(TransactionRequest.changePin("54321".toCharArray(), "54321".toCharArray()))); equal(0, f.bank.history("12345").size());
        }});
        test("T33", "流水仅属于当前账号且倒序", () -> { try (Fixture f = new Fixture()) {
            f.login(); String first = f.withdraw("100").receiptId(); String second = f.withdraw("200").receiptId();
            var r = f.atm.execute(TransactionRequest.of(TransactionRequest.Type.HISTORY)); equal(second, r.history().get(0).transactionId());
            equal(first, r.history().get(1).transactionId()); equal(0, f.bank.history("67890").size());
        }});
        test("T34", "快照文本往返和无明文 PIN", () -> { try (Fixture f = new Fixture()) {
            f.login(); f.withdraw("100"); byte[] encoded = StateCodec.encode(f.store.load().orElseThrow());
            String text = new String(encoded, StandardCharsets.UTF_8);
            check(!text.matches("(?s).*=\\s*(54321|98765)[\\r\\n].*"), "plaintext PIN property leaked");
            BankState decoded = StateCodec.decode(encoded); equal(499, decoded.cashBills()); equal(1, decoded.ledger().size());
        }});
        test("T35", "文件重启保留余额流水钞箱和失败次数", () -> {
            Path dir = Files.createTempDirectory("atm-restart-"); MutableClock clock = new MutableClock();
            try (BankDatabase bank = new BankDatabase(new FileStateStore(dir), new Pbkdf2PinHasher(), clock, new StandardWithdrawalPolicy())) {
                ATM atm = controller(bank, new CashDispenser(), clock); atm.login("12345", "54321".toCharArray());
                atm.execute(TransactionRequest.amount(TransactionRequest.Type.WITHDRAWAL, Money.yuan("100")));
                bank.authenticateUser("67890", "00000".toCharArray());
            }
            try (BankDatabase bank = new BankDatabase(new FileStateStore(dir), new Pbkdf2PinHasher(), clock, new StandardWithdrawalPolicy())) {
                equal(Money.yuan("900"), bank.getAccountView("12345").availableBalance()); equal(499, bank.cashBills()); equal(1, bank.history("12345").size());
                try (FileStateStore ignored = new FileStateStore(Files.createTempDirectory("atm-readable-"))) { check(ignored.load().isEmpty(), "new directory"); }
            }
            equal(1, StateCodec.decode(Files.readAllBytes(dir.resolve("atm.snapshot"))).account("67890").getFailedAttempts());
        });
        test("T36", "同一数据目录独占锁", () -> {
            Path dir = Files.createTempDirectory("atm-lock-");
            try (FileStateStore first = new FileStateStore(dir)) {
                check(first.load().isEmpty(), "empty");
                try (FileStateStore second = new FileStateStore(dir)) { second.load(); throw new AssertionError("duplicate lock accepted"); }
                catch (IOException expected) { }
            }
        });
        test("T37", "损坏快照拒绝且不覆盖原文件", () -> {
            Path dir = Files.createTempDirectory("atm-corrupt-"); Path file = dir.resolve("atm.snapshot");
            byte[] bytes = StateCodec.encode(BankState.demo(new Pbkdf2PinHasher())); bytes[bytes.length - 8] ^= 1; Files.write(file, bytes);
            try (FileStateStore store = new FileStateStore(dir)) {
                try { store.load(); throw new AssertionError("corruption accepted"); } catch (IOException expected) { }
            }
            check(Arrays.equals(bytes, Files.readAllBytes(file)), "corrupt file overwritten");
        });
        test("T38", "账户及待审核差额不变量", () -> {
            BankState state = BankState.demo(new Pbkdf2PinHasher()); state.removePending("DEMO-PENDING-001"); invalid(state::validate);
        });
        test("T39", "并发转账无丢失更新", () -> { try (Fixture f = new Fixture(seed("10000", 500))) {
            ExecutorService pool = Executors.newFixedThreadPool(4);
            try {
                List<Future<?>> jobs = new ArrayList<>();
                for (int i = 0; i < 20; i++) jobs.add(pool.submit(() -> f.bank.transfer("12345", "67890", Money.yuan("10"))));
                for (Future<?> job : jobs) job.get(); equal(Money.yuan("10800"), f.bank.getAccountView("12345").availableBalance());
                equal(Money.yuan("2200"), f.bank.getAccountView("67890").availableBalance()); equal(20, f.bank.history("12345").size());
            } finally { pool.shutdownNow(); }
        }});
        test("T40", "仓储失败不推进认证失败次数", () -> { try (Fixture f = new Fixture()) {
            f.store.failNext = true; error("STORAGE_FAILURE", () -> f.atm.login("12345", "00000".toCharArray()));
            equal(0, f.store.load().orElseThrow().account("12345").getFailedAttempts());
        }});
        Path report = Path.of(args.length == 0 ? "docs/test-results.md" : args[0]); Files.createDirectories(report.toAbsolutePath().getParent());
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(report, StandardCharsets.UTF_8))) {
            out.println("# 自动测试结果\n\n执行时间：" + ZonedDateTime.now(ZoneId.of("Asia/Shanghai")));
            out.println("\n运行环境：" + System.getProperty("java.version") + " / " + System.getProperty("os.name"));
            out.println("\n通过 " + (results.size() - failed) + " / " + results.size() + "，失败 " + failed + "。\n");
            out.println("| 编号 | 验证内容 | 结果 | 毫秒 |\n| --- | --- | --- | --- |");
            for (String[] r : results) out.println("| " + String.join(" | ", r) + " |");
        }
        System.out.println("TOTAL " + results.size() + " FAILED " + failed); if (failed != 0) System.exit(1);
    }
}
