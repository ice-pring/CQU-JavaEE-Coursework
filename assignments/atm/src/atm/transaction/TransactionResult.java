package atm.transaction;

import atm.domain.AccountView;
import atm.domain.LedgerEntry;
import java.util.List;

public record TransactionResult(boolean cancelled, String message, AccountView account,
                                String receiptId, List<LedgerEntry> history) {
    public TransactionResult { history = List.copyOf(history); }
}
