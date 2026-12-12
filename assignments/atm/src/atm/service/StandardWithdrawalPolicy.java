package atm.service;

import atm.domain.Account;
import atm.domain.Money;
import java.time.LocalDate;
import java.util.Set;

/** 策略实现：教学菜单限制和单日额度。先余额、后额度，钞箱由设备检查。 */
public final class StandardWithdrawalPolicy implements WithdrawalPolicy {
    public static final Set<Long> CHOICES = Set.of(10_000L, 20_000L, 50_000L, 100_000L, 200_000L);
    @Override public void validate(Account account, Money amount, LocalDate today) {
        if (!CHOICES.contains(amount.cents()))
            throw new BusinessException("INVALID_WITHDRAWAL", "取款金额请选择 100、200、500、1000 或 2000 元");
        if (amount.compareTo(account.getAvailableBalance()) > 0)
            throw new BusinessException("INSUFFICIENT_BALANCE", "账户可用余额不足，请重新选择取款金额");
        if (account.withdrawnOn(today).plus(amount).compareTo(dailyLimit()) > 0)
            throw new BusinessException("DAILY_LIMIT", "超过当日取款限额 5000 元");
    }
    @Override public Money dailyLimit() { return Money.yuan("5000"); }
}
