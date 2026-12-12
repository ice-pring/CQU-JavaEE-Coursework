package campusloop.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

// 使用可控时钟验证在线超时边界，以及多标签页心跳/关闭事件的先后关系。
class PresenceRegistryTest {
  @Test
  void expiresAtHeartbeatBoundaryWithoutLosingLastSeen() {
    var clock = new ControlledClock();
    var registry = new PresenceRegistry(clock);
    assertThat(registry.status(42).minutesAgo()).isNull();
    registry.pulse("session", "mobile", 42, 1, true);
    registry.pulse("session", "desktop", 42, 1, true);
    assertThat(registry.total()).isEqualTo(1);
    registry.pulse("session", "mobile", 42, 2, false);
    clock.offset = 34_999;
    assertThat(registry.status(42).online()).isTrue();
    clock.offset++;
    assertThat(registry.total()).isZero();
    assertThat(registry.status(42)).isEqualTo(new PresenceRegistry.Status(false, 0L));
    clock.offset = 60_000;
    assertThat(registry.status(42)).isEqualTo(new PresenceRegistry.Status(false, 1L));
  }

  @Test
  void closingATabWinsAgainstAnOlderHeartbeatAndKeepsOtherTabs() {
    var registry = new PresenceRegistry(new ControlledClock());
    registry.pulse("session", "first", 42, 2, false);
    registry.pulse("session", "first", 42, 1, true);
    assertThat(registry.status(42).online()).isFalse();
    registry.pulse("session", "first", 42, 3, true);
    registry.pulse("session", "second", 42, 1, true);
    registry.pulse("session", "first", 42, 4, false);
    assertThat(registry.status(42).online()).isTrue();
    registry.leave("session");
    assertThat(registry.status(42).online()).isFalse();
  }

  private static final class ControlledClock extends Clock {
    long offset;
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    @Override public Instant instant() { return Instant.EPOCH.plusMillis(offset); }
  }
}
