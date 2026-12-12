package atm;

import atm.domain.AccountView;
import atm.service.BankDatabase;
import atm.service.BusinessException;
import atm.transaction.*;
import java.time.*;
import java.util.Arrays;

/** MVC 控制器：掌管认证和会话。业务操作从同一 execute 入口多态分派。 */
public final class ATM {
    public enum SessionState { LOGGED_OUT, AUTHENTICATED, EXPIRED }
    private final BankDatabase bank;
    private final TransactionFactory factory;
    private final Clock clock;
    private final Duration timeout;
    private String currentAccountNumber;
    private Instant lastActivity;
    private SessionState state = SessionState.LOGGED_OUT;

    public ATM(BankDatabase bank, TransactionFactory factory, Clock clock, Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) throw new IllegalArgumentException("会话期限必须为正");
        this.bank = bank; this.factory = factory; this.clock = clock; this.timeout = timeout;
    }
    public synchronized AccountView login(String number, char[] pin) {
        logout();
        try {
            if (!bank.authenticateUser(number, pin))
                throw new BusinessException("AUTH_FAILED", "账号或密码错误，或账户处于锁定期。连续三次错误锁定五分钟");
            currentAccountNumber = number;
            lastActivity = clock.instant();
            state = SessionState.AUTHENTICATED;
            return bank.getAccountView(number);
        } finally { Arrays.fill(pin, '\0'); }
    }
    private void checkExpiry() {
        if (state == SessionState.AUTHENTICATED
                && !clock.instant().isBefore(lastActivity.plus(timeout))) {
            currentAccountNumber = null;
            state = SessionState.EXPIRED;
        }
    }
    public synchronized SessionState state() { checkExpiry(); return state; }
    private void requireAuthenticated() {
        checkExpiry();
        if (state != SessionState.AUTHENTICATED)
            throw new BusinessException(state == SessionState.EXPIRED ? "SESSION_EXPIRED" : "AUTH_REQUIRED",
                    state == SessionState.EXPIRED ? "会话已超时，请重新登录" : "请先登录");
        lastActivity = clock.instant();
    }
    public synchronized TransactionResult execute(TransactionRequest request) {
        try (request) {
            requireAuthenticated();
            Transaction currentTransaction = factory.create(currentAccountNumber, request);
            TransactionResult result = currentTransaction.execute();  // 父类引用调用子类实现。
            if (request.type() == TransactionRequest.Type.CHANGE_PIN && !result.cancelled()) logout();
            return result;
        } catch (BusinessException e) {
            if (e.code().equals("AUTH_FAILED")) logout();
            throw e;
        }
    }
    public synchronized void logout() {
        currentAccountNumber = null; lastActivity = null; state = SessionState.LOGGED_OUT;
    }
}
