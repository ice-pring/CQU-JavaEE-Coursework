package atm.service;

import atm.domain.Account;
import atm.domain.Money;
import java.time.LocalDate;

public interface WithdrawalPolicy {
    void validate(Account account, Money amount, LocalDate today);
    Money dailyLimit();
}
