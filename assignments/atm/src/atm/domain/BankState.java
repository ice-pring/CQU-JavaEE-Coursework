package atm.domain;

import atm.security.PinHasher;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** 仅银行服务和快照编解码器持有；对 UI 不暴露可写状态。 */
public final class BankState {
    private final Map<String, Account> accounts;
    private final List<LedgerEntry> ledger;
    private final List<PendingDeposit> pending;
    private final PinHasher.Credential adminCredential;
    private int cashBills;

    public BankState(Map<String, Account> accounts, int cashBills, List<LedgerEntry> ledger,
                     List<PendingDeposit> pending, PinHasher.Credential adminCredential) {
        this.accounts = new LinkedHashMap<>(accounts);
        this.cashBills = cashBills;
        this.ledger = new ArrayList<>(ledger);
        this.pending = new ArrayList<>(pending);
        this.adminCredential = Objects.requireNonNull(adminCredential);
        validate();
    }
    public BankState copy() { return new BankState(accounts, cashBills, ledger, pending, adminCredential); }
    public Collection<Account> accounts() { return List.copyOf(accounts.values()); }
    public Account account(String number) { return accounts.get(number); }
    public void put(Account account) { accounts.put(account.getAccountNumber(), account); }
    public List<LedgerEntry> ledger() { return List.copyOf(ledger); }
    public List<PendingDeposit> pending() { return List.copyOf(pending); }
    public void addEntry(LedgerEntry entry) { ledger.add(entry); }
    public void addPending(PendingDeposit deposit) { pending.add(deposit); }
    public void removePending(String id) { pending.removeIf(p -> p.id().equals(id)); }
    public int cashBills() { return cashBills; }
    public void cashBills(int count) {
        if (count < 0) throw new IllegalArgumentException("钞箱张数不能为负");
        cashBills = count;
    }
    public PinHasher.Credential adminCredential() { return adminCredential; }

    public void validate() {
        if (accounts.isEmpty() || accounts.size() > 100_000 || ledger.size() > 100_000
                || pending.size() > 100_000 || cashBills < 0 || cashBills > 100_000)
            throw new IllegalArgumentException("快照账户或钞箱状态无效");
        Set<String> ids = new HashSet<>();
        Map<String, Money> pendingTotals = new HashMap<>();
        for (PendingDeposit p : pending) {
            if (!accounts.containsKey(p.accountNumber()) || !ids.add(p.id()))
                throw new IllegalArgumentException("待审核存款有无效账户或重复编号");
            pendingTotals.merge(p.accountNumber(), p.amount(), Money::plus);
        }
        for (Map.Entry<String, Account> e : accounts.entrySet()) {
            Account a = e.getValue();
            if (!e.getKey().equals(a.getAccountNumber())
                    || !a.getTotalBalance().minus(a.getAvailableBalance())
                    .equals(pendingTotals.getOrDefault(e.getKey(), Money.ZERO)))
                throw new IllegalArgumentException("待审核金额与余额差额不一致");
        }
        Set<String> entryKeys = new HashSet<>();
        for (LedgerEntry e : ledger)
            if (!accounts.containsKey(e.accountNumber())
                    || !entryKeys.add(e.transactionId() + ":" + e.accountNumber()))
                throw new IllegalArgumentException("流水账户无效或流水重复");
    }

    public static BankState demo(PinHasher hasher) {
        Map<String, Account> accounts = new LinkedHashMap<>();
        accounts.put("12345", new Account("12345", hasher.hash("54321".toCharArray()),
                Money.yuan("1000"), Money.yuan("1200"), 0, Instant.EPOCH, LocalDate.MIN, Money.ZERO));
        accounts.put("67890", new Account("67890", hasher.hash("98765".toCharArray()),
                Money.yuan("2000"), Money.yuan("2000"), 0, Instant.EPOCH, LocalDate.MIN, Money.ZERO));
        return new BankState(accounts, 500, List.of(), List.of(
                new PendingDeposit("DEMO-PENDING-001", "12345", Money.yuan("200"), Instant.EPOCH)),
                hasher.hash("24680".toCharArray()));
    }
}
