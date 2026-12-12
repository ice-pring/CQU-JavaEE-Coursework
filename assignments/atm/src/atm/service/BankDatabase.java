package atm.service;

import atm.domain.*;
import atm.hardware.CashDispenser;
import atm.persistence.StateStore;
import atm.security.PinHasher;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.function.Function;

/** 账户数据的唯一业务入口。校验、修改、流水与仓储提交在同一临界区内。 */
public final class BankDatabase implements AutoCloseable {
    private final StateStore store;
    private final PinHasher pinHasher;
    private final Clock clock;
    private final WithdrawalPolicy withdrawalPolicy;
    private BankState committed;
    private int adminFailures;
    private Instant adminLockedUntil = Instant.EPOCH;

    public BankDatabase(StateStore store, PinHasher pinHasher, Clock clock,
                        WithdrawalPolicy withdrawalPolicy) throws IOException {
        this.store = Objects.requireNonNull(store);
        this.pinHasher = Objects.requireNonNull(pinHasher);
        this.clock = Objects.requireNonNull(clock);
        this.withdrawalPolicy = Objects.requireNonNull(withdrawalPolicy);
        Optional<BankState> loaded = store.load();
        if (loaded.isPresent()) committed = loaded.get();
        else {
            BankState seed = BankState.demo(pinHasher);
            store.save(seed);
            committed = seed;
        }
    }

    private <T> T update(Function<BankState, T> action) {
        BankState working = committed.copy();
        try {
            T result = action.apply(working);
            working.validate();
            store.save(working);                 // 提交成功之前，UI 仍只能读取旧状态。
            committed = working;                 // 发布提交结果的唯一位置。
            return result;
        } catch (IOException e) {
            throw new BusinessException("STORAGE_FAILURE", "数据保存失败，交易未提交，请检查数据目录", e);
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new BusinessException("AMOUNT_RANGE", "操作超出金额或状态范围，交易未提交", e);
        }
    }

    private Account account(BankState state, String number) {
        Account a = state.account(number);
        if (a == null) throw new BusinessException("ACCOUNT_NOT_FOUND", "目标账户不存在");
        return a;
    }
    public static boolean validPin(char[] pin) {
        if (pin == null || pin.length != 5) return false;
        for (char c : pin) if (c < '0' || c > '9') return false;
        return true;
    }

    public synchronized boolean authenticateUser(String number, char[] pin) {
        Account a = committed.account(number);
        if (a == null || a.isLocked(clock.instant())) return false;
        if (validPin(pin) && pinHasher.verify(pin, a.getCredential())) {
            if (a.getFailedAttempts() != 0 || !a.getLockedUntil().equals(Instant.EPOCH))
                update(s -> { s.put(a.authenticationState(0, Instant.EPOCH)); return null; });
            return true;
        }
        int prior = a.getFailedAttempts() == 3 ? 0 : a.getFailedAttempts();
        int attempts = prior + 1;
        Instant lock = attempts == 3 ? clock.instant().plus(Duration.ofMinutes(5)) : Instant.EPOCH;
        update(s -> { s.put(a.authenticationState(attempts, lock)); return null; });
        return false;
    }

    public synchronized AccountView getAccountView(String number) {
        Account a = account(committed, number);
        return new AccountView(number, a.getAvailableBalance(), a.getTotalBalance(),
                a.withdrawnOn(LocalDate.now(clock)), withdrawalPolicy.dailyLimit());
    }
    public synchronized List<LedgerEntry> history(String number) {
        account(committed, number);
        List<LedgerEntry> entries = new ArrayList<>(committed.ledger().stream()
                .filter(e -> e.accountNumber().equals(number)).toList());
        Collections.reverse(entries);
        return List.copyOf(entries);
    }
    public synchronized int cashBills() { return committed.cashBills(); }

    public synchronized String withdraw(String number, Money amount, CashDispenser dispenser) {
        return update(s -> {
            Account a = account(s, number);
            LocalDate today = LocalDate.now(clock);
            withdrawalPolicy.validate(a, amount, today);
            if (!dispenser.isSufficientCashAvailable(amount, s.cashBills()))
                throw new BusinessException("CASH_SHORTAGE", "钞箱现金不足，请重新选择较小金额");
            s.put(a.withdraw(amount, today));      // 课堂顺序：先在工作副本扣款，再模拟出钞。
            dispenser.dispenseCash(s, amount);
            return append(s, number, LedgerEntry.Kind.WITHDRAWAL, amount.negate(), "", newId());
        });
    }

    public synchronized String deposit(String number, Money amount) {
        validatePositiveLimit(amount, Money.yuan("20000"));
        return update(s -> {
            Account a = account(s, number);
            String id = newId();
            s.put(a.credit(amount, true));
            s.addPending(new PendingDeposit(id, number, amount, clock.instant()));
            return append(s, number, LedgerEntry.Kind.DEPOSIT_PENDING, amount, "", id);
        });
    }

    public synchronized String transfer(String from, String to, Money amount) {
        validatePositiveLimit(amount, Money.yuan("20000"));
        if (Objects.equals(from, to)) throw new BusinessException("SELF_TRANSFER", "不能向当前账户转账");
        return update(s -> {
            Account source = account(s, from);
            Account target = account(s, to);
            if (amount.compareTo(source.getAvailableBalance()) > 0)
                throw new BusinessException("INSUFFICIENT_BALANCE", "账户可用余额不足");
            s.put(source.debit(amount));
            s.put(target.credit(amount, false));
            String id = newId();
            append(s, from, LedgerEntry.Kind.TRANSFER_OUT, amount.negate(), to, id);
            append(s, to, LedgerEntry.Kind.TRANSFER_IN, amount, from, id);
            return id;
        });
    }

    public synchronized String changePin(String number, char[] oldPin, char[] newPin) {
        if (!validPin(newPin)) throw new BusinessException("INVALID_PIN", "新密码必须是五位数字");
        if (!authenticateUser(number, oldPin))
            throw new BusinessException("AUTH_FAILED", "旧密码验证失败，会话已结束");
        if (Arrays.equals(oldPin, newPin)) throw new BusinessException("SAME_PIN", "新密码应与旧密码不同");
        return update(s -> {
            s.put(account(s, number).changePin(pinHasher.hash(newPin)));
            return append(s, number, LedgerEntry.Kind.PIN_CHANGED, Money.ZERO, "", newId());
        });
    }

    /** 独立后台授权，令牌不能由 UI 自行构造，也不能用于另一银行实例。 */
    public static final class MaintenanceToken {
        private final BankDatabase owner;
        private final Instant expiresAt;
        private MaintenanceToken(BankDatabase owner, Instant expiresAt) {
            this.owner = owner; this.expiresAt = expiresAt;
        }
    }
    public synchronized MaintenanceToken authenticateAdministrator(char[] pin) {
        if (clock.instant().isBefore(adminLockedUntil))
            throw new BusinessException("ADMIN_LOCKED", "后台认证暂时锁定");
        if (!validPin(pin) || !pinHasher.verify(pin, committed.adminCredential())) {
            if (++adminFailures >= 3) {
                adminLockedUntil = clock.instant().plus(Duration.ofMinutes(5));
                adminFailures = 0;
            }
            throw new BusinessException("AUTH_FAILED", "后台密码不正确");
        }
        adminFailures = 0;
        return new MaintenanceToken(this, clock.instant().plus(Duration.ofMinutes(5)));
    }
    private void requireMaintenance(MaintenanceToken token) {
        if (token == null || token.owner != this || !clock.instant().isBefore(token.expiresAt))
            throw new BusinessException("ADMIN_REQUIRED", "后台授权无效或过期，请重新认证");
    }
    public synchronized List<PendingDeposit> pendingDeposits(MaintenanceToken token) {
        requireMaintenance(token);
        return committed.pending();
    }
    public synchronized String approveDeposit(String id, MaintenanceToken token) {
        requireMaintenance(token);
        return update(s -> {
            PendingDeposit d = s.pending().stream().filter(p -> p.id().equals(id)).findFirst()
                    .orElseThrow(() -> new BusinessException("DEPOSIT_NOT_FOUND", "存款不存在或已经审核"));
            s.put(account(s, d.accountNumber()).settle(d.amount()));
            s.removePending(id);
            return append(s, d.accountNumber(), LedgerEntry.Kind.DEPOSIT_SETTLED, Money.ZERO, id, newId());
        });
    }

    private void validatePositiveLimit(Money amount, Money limit) {
        if (!amount.isPositive() || amount.compareTo(limit) > 0)
            throw new BusinessException("INVALID_AMOUNT", "金额必须大于 0 且不超过 " + limit + " 元");
    }
    private String append(BankState s, String number, LedgerEntry.Kind kind,
                          Money amount, String other, String id) {
        Account a = account(s, number);
        s.addEntry(new LedgerEntry(id, clock.instant(), number, kind, amount,
                a.getAvailableBalance(), a.getTotalBalance(), other));
        return id;
    }
    private String newId() { return UUID.randomUUID().toString(); }
    @Override public synchronized void close() throws IOException { store.close(); }
}
