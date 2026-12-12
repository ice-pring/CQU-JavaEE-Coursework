package atm.hardware;

import atm.domain.BankState;
import atm.domain.Money;
import atm.service.BusinessException;

/** 模拟出钞器只改变工作副本，真实设备需要持久化预约和人工对账。 */
public final class CashDispenser {
    public static final long DENOMINATION_CENTS = 10_000;
    private boolean failNext;

    public boolean isSufficientCashAvailable(Money amount, int count) {
        return amount.isPositive() && amount.cents() % DENOMINATION_CENTS == 0
                && amount.cents() / DENOMINATION_CENTS <= count;
    }
    public synchronized void dispenseCash(BankState working, Money amount) {
        if (failNext) {
            failNext = false;
            throw new BusinessException("DISPENSER_FAILURE", "模拟出钞器故障，交易未提交，余额保持不变");
        }
        if (!isSufficientCashAvailable(amount, working.cashBills()))
            throw new BusinessException("CASH_SHORTAGE", "钞箱现金不足，请重新选择较小金额");
        working.cashBills(working.cashBills() - Math.toIntExact(amount.cents() / DENOMINATION_CENTS));
    }
    /** 故障注入入口，用于验收而非客户操作。 */
    public synchronized void failNextDispense() { failNext = true; }
}
