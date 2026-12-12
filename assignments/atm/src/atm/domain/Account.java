package atm.domain;

import atm.security.PinHasher.Credential;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/** 账户采用不可变对象，工作副本不会意外修改已提交的账户。 */
public final class Account {
    private final String accountNumber;
    private final Credential credential;
    private final Money availableBalance;
    private final Money totalBalance;
    private final int failedAttempts;
    private final Instant lockedUntil;
    private final LocalDate withdrawalDate;
    private final Money dailyWithdrawn;

    public Account(String accountNumber, Credential credential, Money availableBalance,
                   Money totalBalance, int failedAttempts, Instant lockedUntil,
                   LocalDate withdrawalDate, Money dailyWithdrawn) {
        if (accountNumber == null || !accountNumber.matches("[0-9]{5}"))
            throw new IllegalArgumentException("账号必须是五位数字");
        if (availableBalance.cents() < 0 || availableBalance.compareTo(totalBalance) > 0
                || dailyWithdrawn.cents() < 0 || failedAttempts < 0 || failedAttempts > 3)
            throw new IllegalArgumentException("账户状态不满足余额或认证不变量");
        this.accountNumber = accountNumber;
        this.credential = Objects.requireNonNull(credential);
        this.availableBalance = availableBalance;
        this.totalBalance = totalBalance;
        this.failedAttempts = failedAttempts;
        this.lockedUntil = Objects.requireNonNull(lockedUntil);
        this.withdrawalDate = Objects.requireNonNull(withdrawalDate);
        this.dailyWithdrawn = dailyWithdrawn;
    }

    public String getAccountNumber() { return accountNumber; }
    public Credential getCredential() { return credential; }
    public Money getAvailableBalance() { return availableBalance; }
    public Money getTotalBalance() { return totalBalance; }
    public int getFailedAttempts() { return failedAttempts; }
    public Instant getLockedUntil() { return lockedUntil; }
    public LocalDate getWithdrawalDate() { return withdrawalDate; }
    public Money getDailyWithdrawn() { return dailyWithdrawn; }
    public Money withdrawnOn(LocalDate date) {
        return date.equals(withdrawalDate) ? dailyWithdrawn : Money.ZERO;
    }
    public boolean isLocked(Instant now) { return now.isBefore(lockedUntil); }

    private Account copy(Credential pin, Money available, Money total, int attempts,
                         Instant lock, LocalDate date, Money withdrawn) {
        return new Account(accountNumber, pin, available, total, attempts, lock, date, withdrawn);
    }
    public Account debit(Money amount) {
        return copy(credential, availableBalance.minus(amount), totalBalance.minus(amount),
                failedAttempts, lockedUntil, withdrawalDate, dailyWithdrawn);
    }
    public Account withdraw(Money amount, LocalDate date) {
        return copy(credential, availableBalance.minus(amount), totalBalance.minus(amount),
                failedAttempts, lockedUntil, date, withdrawnOn(date).plus(amount));
    }
    public Account credit(Money amount, boolean pending) {
        return copy(credential, pending ? availableBalance : availableBalance.plus(amount),
                totalBalance.plus(amount), failedAttempts, lockedUntil, withdrawalDate, dailyWithdrawn);
    }
    public Account settle(Money amount) {
        return copy(credential, availableBalance.plus(amount), totalBalance, failedAttempts,
                lockedUntil, withdrawalDate, dailyWithdrawn);
    }
    public Account authenticationState(int attempts, Instant lock) {
        return copy(credential, availableBalance, totalBalance, attempts, lock, withdrawalDate, dailyWithdrawn);
    }
    public Account changePin(Credential pin) {
        return copy(pin, availableBalance, totalBalance, 0, Instant.EPOCH, withdrawalDate, dailyWithdrawn);
    }
}
