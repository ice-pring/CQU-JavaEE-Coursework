package atm.transaction;

import atm.domain.Money;
import java.util.Arrays;
import java.util.Objects;

/** 用户请求只含操作参数，账号从受控会话取得，不能由请求冒充。 */
public final class TransactionRequest implements AutoCloseable {
    public enum Type { BALANCE, WITHDRAWAL, DEPOSIT, TRANSFER, HISTORY, CHANGE_PIN }
    private final Type type;
    private final Money amount;
    private final String target;
    private final boolean envelopeReceived;
    private final char[] oldPin;
    private final char[] newPin;

    private TransactionRequest(Type type, Money amount, String target, boolean envelope,
                               char[] oldPin, char[] newPin) {
        this.type = Objects.requireNonNull(type);
        this.amount = Objects.requireNonNull(amount);
        this.target = Objects.requireNonNull(target);
        this.envelopeReceived = envelope;
        this.oldPin = oldPin.clone(); this.newPin = newPin.clone();
    }
    public static TransactionRequest of(Type type) { return amount(type, Money.ZERO); }
    public static TransactionRequest amount(Type type, Money amount) {
        return new TransactionRequest(type, amount, "", false, new char[0], new char[0]);
    }
    public static TransactionRequest deposit(Money amount, boolean envelope) {
        return new TransactionRequest(Type.DEPOSIT, amount, "", envelope, new char[0], new char[0]);
    }
    public static TransactionRequest transfer(String target, Money amount) {
        return new TransactionRequest(Type.TRANSFER, amount, target, false, new char[0], new char[0]);
    }
    public static TransactionRequest changePin(char[] oldPin, char[] newPin) {
        return new TransactionRequest(Type.CHANGE_PIN, Money.ZERO, "", false, oldPin, newPin);
    }
    public Type type() { return type; }
    public Money amount() { return amount; }
    public String target() { return target; }
    public boolean envelopeReceived() { return envelopeReceived; }
    public char[] oldPin() { return oldPin.clone(); }
    public char[] newPin() { return newPin.clone(); }
    @Override public void close() { Arrays.fill(oldPin, '\0'); Arrays.fill(newPin, '\0'); }
}
