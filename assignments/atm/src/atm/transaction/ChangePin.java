package atm.transaction;

import atm.service.BankDatabase;
import java.util.Arrays;

public final class ChangePin extends Transaction {
    private final char[] oldPin;
    private final char[] newPin;
    public ChangePin(String number, BankDatabase bank, char[] oldPin, char[] newPin) {
        super(number, bank); this.oldPin = oldPin; this.newPin = newPin;
    }
    @Override public TransactionResult execute() {
        try {
            String id = getBankDatabase().changePin(getAccountNumber(), oldPin, newPin);
            return success("密码修改成功，请使用新密码重新登录", id);
        } finally { Arrays.fill(oldPin, '\0'); Arrays.fill(newPin, '\0'); }
    }
}
