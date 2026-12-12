package atm.transaction;

import atm.service.BankDatabase;
import java.util.List;

/** 命令模式的抽象命令，保留课件 public abstract execute 的多态入口。 */
public abstract class Transaction {
    private final String accountNumber;
    private final BankDatabase bankDatabase;
    protected Transaction(String accountNumber, BankDatabase bankDatabase) {
        this.accountNumber = accountNumber; this.bankDatabase = bankDatabase;
    }
    public final String getAccountNumber() { return accountNumber; }
    protected final BankDatabase getBankDatabase() { return bankDatabase; }
    protected final TransactionResult success(String message, String receipt) {
        return new TransactionResult(false, message, bankDatabase.getAccountView(accountNumber), receipt, List.of());
    }
    protected final TransactionResult cancel() {
        return new TransactionResult(true, "交易已取消，账户余额保持不变", bankDatabase.getAccountView(accountNumber), "", List.of());
    }
    public abstract TransactionResult execute();
}
