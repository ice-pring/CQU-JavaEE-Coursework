package atm.domain;

import java.time.Instant;
import java.util.Objects;

public record PendingDeposit(String id, String accountNumber, Money amount, Instant createdAt) {
    public PendingDeposit {
        if (id == null || id.isBlank() || accountNumber == null || !accountNumber.matches("[0-9]{5}")
                || amount == null || !amount.isPositive())
            throw new IllegalArgumentException("待审核存款格式无效");
        Objects.requireNonNull(createdAt);
    }
}
