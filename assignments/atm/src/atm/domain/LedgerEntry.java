package atm.domain;

import java.time.Instant;
import java.util.Objects;

/** amount 是总余额变化量。审核只改变可用余额，因此其 amount 为零。 */
public record LedgerEntry(String transactionId, Instant occurredAt, String accountNumber,
                          Kind kind, Money amount, Money availableAfter, Money totalAfter,
                          String counterparty) {
    public enum Kind { WITHDRAWAL, DEPOSIT_PENDING, DEPOSIT_SETTLED, TRANSFER_OUT, TRANSFER_IN, PIN_CHANGED }
    public LedgerEntry {
        if (transactionId == null || transactionId.isBlank() || accountNumber == null
                || !accountNumber.matches("[0-9]{5}") || availableAfter.cents() < 0
                || availableAfter.compareTo(totalAfter) > 0)
            throw new IllegalArgumentException("流水格式无效");
        Objects.requireNonNull(occurredAt);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(amount);
        Objects.requireNonNull(counterparty);
    }
}
