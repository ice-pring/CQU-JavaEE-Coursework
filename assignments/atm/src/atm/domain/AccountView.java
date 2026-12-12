package atm.domain;

/** 提供给界面的只读视图，不含密码凭据。 */
public record AccountView(String accountNumber, Money availableBalance, Money totalBalance,
                          Money dailyWithdrawn, Money dailyLimit) {
    public Money pendingBalance() { return totalBalance.minus(availableBalance); }
    public String maskedNumber() { return "***" + accountNumber.substring(3); }
}
