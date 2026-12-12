package atm.transaction;

import atm.domain.Money;
import atm.hardware.DepositSlot;
import atm.service.BankDatabase;

public final class Deposit extends Transaction {
    private final Money amount;
    private final boolean envelopeReceived;
    private final DepositSlot depositSlot;
    public Deposit(String number, BankDatabase bank, Money amount, boolean envelope, DepositSlot slot) {
        super(number, bank); this.amount = amount; this.envelopeReceived = envelope; this.depositSlot = slot;
    }
    @Override public TransactionResult execute() {
        if (amount.equals(Money.ZERO) || !depositSlot.isEnvelopeReceived(envelopeReceived)) return cancel();
        String id = getBankDatabase().deposit(getAccountNumber(), amount);
        return success("已收到存款信封 ¥" + amount + "，总余额已增加，审核后计入可用余额", id);
    }
}
