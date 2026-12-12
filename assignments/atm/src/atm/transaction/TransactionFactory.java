package atm.transaction;

import atm.hardware.CashDispenser;
import atm.hardware.DepositSlot;
import atm.service.BankDatabase;

/** 简单工厂集中创建命令。它不是 GoF 的 Factory Method 模式。 */
public final class TransactionFactory {
    private final BankDatabase bank;
    private final CashDispenser dispenser;
    private final DepositSlot slot;
    public TransactionFactory(BankDatabase bank, CashDispenser dispenser, DepositSlot slot) {
        this.bank = bank; this.dispenser = dispenser; this.slot = slot;
    }
    public Transaction create(String number, TransactionRequest request) {
        return switch (request.type()) {
            case BALANCE -> new BalanceInquiry(number, bank);
            case WITHDRAWAL -> new Withdrawal(number, bank, request.amount(), dispenser);
            case DEPOSIT -> new Deposit(number, bank, request.amount(), request.envelopeReceived(), slot);
            case TRANSFER -> new Transfer(number, bank, request.target(), request.amount());
            case HISTORY -> new HistoryInquiry(number, bank);
            case CHANGE_PIN -> new ChangePin(number, bank, request.oldPin(), request.newPin());
        };
    }
}
