package campusloop.service.dto;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** 时间显示：内部保存 {@link Instant}，展示时统一按 Asia/Shanghai 转换。 */
public final class TimeText {

    /** 业务时区。 */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZONE);

    private TimeText() {
    }

    public static String format(Instant instant) {
        return instant == null ? "—" : FORMATTER.format(instant);
    }
}
