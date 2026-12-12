package atm.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 不可变金额值对象。内部以整数分存储，禁止二进制浮点金额。 */
public record Money(long cents) implements Comparable<Money> {
    public static final Money ZERO = new Money(0);
    public static final long MAX_CENTS = 1_000_000_000L;

    public Money {
        if (cents < -MAX_CENTS || cents > MAX_CENTS)
            throw new IllegalArgumentException("金额超出教学系统上限 1000 万元");
    }

    public static Money yuan(String text) {
        if (text == null || !text.trim().matches("[0-9]{1,8}(\\.[0-9]{1,2})?"))
            throw new IllegalArgumentException("请输入非负金额，最多两位小数");
        try {
            return new Money(new BigDecimal(text.trim()).movePointRight(2)
                    .setScale(0, RoundingMode.UNNECESSARY).longValueExact());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("金额超出范围", e);
        }
    }

    public Money plus(Money other) { return new Money(Math.addExact(cents, other.cents)); }
    public Money minus(Money other) { return new Money(Math.subtractExact(cents, other.cents)); }
    public Money negate() { return new Money(-cents); }
    public boolean isPositive() { return cents > 0; }
    @Override public int compareTo(Money other) { return Long.compare(cents, other.cents); }
    @Override public String toString() { return BigDecimal.valueOf(cents, 2).toPlainString(); }
}
