package atm.persistence;

import atm.domain.*;
import atm.security.PinHasher.Credential;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** 显式文本协议，避免 Java 对象反序列化。摘要用于检测意外损坏，并非防篡改签名。 */
public final class StateCodec {
    private static final String MAGIC = "ATM-SNAPSHOT/1";
    private StateCodec() { }

    public static byte[] encode(BankState state) throws IOException {
        state.validate();
        Properties p = new Properties();
        p.setProperty("cash", "" + state.cashBills());
        credential(p, "admin", state.adminCredential());
        p.setProperty("accounts", "" + state.accounts().size());
        int i = 0;
        for (Account a : state.accounts()) {
            String k = "a." + i++;
            p.setProperty(k + ".number", a.getAccountNumber());
            credential(p, k, a.getCredential());
            p.setProperty(k + ".available", "" + a.getAvailableBalance().cents());
            p.setProperty(k + ".total", "" + a.getTotalBalance().cents());
            p.setProperty(k + ".attempts", "" + a.getFailedAttempts());
            p.setProperty(k + ".locked", a.getLockedUntil().toString());
            p.setProperty(k + ".date", a.getWithdrawalDate().toString());
            p.setProperty(k + ".daily", "" + a.getDailyWithdrawn().cents());
        }
        p.setProperty("pending", "" + state.pending().size());
        i = 0;
        for (PendingDeposit d : state.pending()) {
            String k = "p." + i++;
            p.setProperty(k + ".id", d.id());
            p.setProperty(k + ".account", d.accountNumber());
            p.setProperty(k + ".amount", "" + d.amount().cents());
            p.setProperty(k + ".time", d.createdAt().toString());
        }
        p.setProperty("ledger", "" + state.ledger().size());
        i = 0;
        for (LedgerEntry e : state.ledger()) {
            String k = "l." + i++;
            p.setProperty(k + ".id", e.transactionId());
            p.setProperty(k + ".time", e.occurredAt().toString());
            p.setProperty(k + ".account", e.accountNumber());
            p.setProperty(k + ".kind", e.kind().name());
            p.setProperty(k + ".amount", "" + e.amount().cents());
            p.setProperty(k + ".available", "" + e.availableAfter().cents());
            p.setProperty(k + ".total", "" + e.totalAfter().cents());
            p.setProperty(k + ".other", e.counterparty());
        }
        StringWriter writer = new StringWriter();
        p.store(writer, "ATM teaching snapshot");
        byte[] payload = writer.toString().getBytes(StandardCharsets.UTF_8);
        String header = MAGIC + "\n" + digest(payload) + "\n";
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(header.getBytes(StandardCharsets.UTF_8));
        output.write(payload);
        return output.toByteArray();
    }

    public static BankState decode(byte[] bytes) throws IOException {
        try {
            String text = new String(bytes, StandardCharsets.UTF_8);
            String[] parts = text.split("\n", 3);
            if (parts.length != 3 || !MAGIC.equals(parts[0])
                    || !digest(parts[2].getBytes(StandardCharsets.UTF_8)).equals(parts[1]))
                throw new IllegalArgumentException("版本或校验摘要错误");
            Properties p = new Properties();
            p.load(new StringReader(parts[2]));
            Map<String, Account> accounts = new LinkedHashMap<>();
            for (int i = 0; i < count(p, "accounts"); i++) {
                String k = "a." + i;
                Account a = new Account(required(p, k + ".number"), credential(p, k),
                        money(p, k + ".available"), money(p, k + ".total"),
                        Math.toIntExact(number(p, k + ".attempts")),
                        Instant.parse(required(p, k + ".locked")),
                        LocalDate.parse(required(p, k + ".date")), money(p, k + ".daily"));
                if (accounts.put(a.getAccountNumber(), a) != null)
                    throw new IllegalArgumentException("重复账户");
            }
            List<PendingDeposit> pending = new ArrayList<>();
            for (int i = 0; i < count(p, "pending"); i++) {
                String k = "p." + i;
                pending.add(new PendingDeposit(required(p, k + ".id"), required(p, k + ".account"),
                        money(p, k + ".amount"), Instant.parse(required(p, k + ".time"))));
            }
            List<LedgerEntry> ledger = new ArrayList<>();
            for (int i = 0; i < count(p, "ledger"); i++) {
                String k = "l." + i;
                ledger.add(new LedgerEntry(required(p, k + ".id"), Instant.parse(required(p, k + ".time")),
                        required(p, k + ".account"), LedgerEntry.Kind.valueOf(required(p, k + ".kind")),
                        money(p, k + ".amount"), money(p, k + ".available"), money(p, k + ".total"),
                        required(p, k + ".other")));
            }
            return new BankState(accounts, Math.toIntExact(number(p, "cash")), ledger, pending, credential(p, "admin"));
        } catch (RuntimeException e) {
            throw new IOException("快照损坏或版本不兼容，已停止加载，原文件保留", e);
        }
    }

    private static String required(Properties p, String k) {
        String value = p.getProperty(k);
        if (value == null) throw new IllegalArgumentException("缺少字段 " + k);
        return value;
    }
    private static long number(Properties p, String k) { return Long.parseLong(required(p, k)); }
    private static Money money(Properties p, String k) { return new Money(number(p, k)); }
    private static int count(Properties p, String k) {
        long n = number(p, k);
        if (n < 0 || n > 100_000) throw new IllegalArgumentException("记录数无效");
        return (int) n;
    }
    private static void credential(Properties p, String k, Credential c) {
        p.setProperty(k + ".salt", c.salt());
        p.setProperty(k + ".hash", c.hash());
    }
    private static Credential credential(Properties p, String k) {
        return new Credential(required(p, k + ".salt"), required(p, k + ".hash"));
    }
    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
