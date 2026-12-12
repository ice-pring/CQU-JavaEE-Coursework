package atm.transaction;

import atm.service.BankDatabase;

public final class HistoryInquiry extends Transaction {
    public HistoryInquiry(String number, BankDatabase bank) { super(number, bank); }
    @Override public TransactionResult execute() {
        return new TransactionResult(false, "交易流水查询成功", getBankDatabase().getAccountView(getAccountNumber()),
                "", getBankDatabase().history(getAccountNumber()));
    }
}
