package atm.transaction;

import atm.domain.Money;
import atm.service.BankDatabase;

public final class Transfer extends Transaction {
    private final Money amount;
    private final String target;
    public Transfer(String number, BankDatabase bank, String target, Money amount) {
        super(number, bank); this.target = target; this.amount = amount;
    }
    @Override public TransactionResult execute() {
        if (amount.equals(Money.ZERO)) return cancel();
        String id = getBankDatabase().transfer(getAccountNumber(), target, amount);
        return success("转账成功，收款账号 ***" + target.substring(3) + "，金额 ¥" + amount, id);
    }
}
