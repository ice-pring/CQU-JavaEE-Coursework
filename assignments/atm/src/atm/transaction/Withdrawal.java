package atm.transaction;

import atm.domain.Money;
import atm.hardware.CashDispenser;
import atm.service.BankDatabase;

public final class Withdrawal extends Transaction {
    private final Money amount;
    private final CashDispenser cashDispenser;
    public Withdrawal(String number, BankDatabase bank, Money amount, CashDispenser dispenser) {
        super(number, bank); this.amount = amount; this.cashDispenser = dispenser;
    }
    @Override public TransactionResult execute() {
        if (amount.equals(Money.ZERO)) return cancel();
        String id = getBankDatabase().withdraw(getAccountNumber(), amount, cashDispenser);
        return success("取款成功，请取走现金 ¥" + amount, id);
    }
}
