package campusloop.test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * 可在测试中手动推进的时钟。
 *
 * <p>预约超时这类行为必须靠注入的 {@link Clock} 验证，不能靠睡眠等待，也不能依赖真实时间。
 */
public final class TestClock extends Clock {

    private final ZoneId zone;
    private Instant instant;

    public TestClock(Instant start, ZoneId zone) {
        this.instant = start;
        this.zone = zone;
    }

    public static TestClock of(Instant start) {
        return new TestClock(start, TestFixture.CLOCK.getZone());
    }

    /** 把时钟向前推进一段时长。 */
    public void advance(Duration duration) {
        instant = instant.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId requested) {
        return new TestClock(instant, requested);
    }

    @Override
    public Instant instant() {
        return instant;
    }
}
