package atm.transaction;

import atm.service.BankDatabase;

public final class BalanceInquiry extends Transaction {
    public BalanceInquiry(String number, BankDatabase bank) { super(number, bank); }
    @Override public TransactionResult execute() { return success("余额查询成功", ""); }
}
