package campusloop.api;

import static org.assertj.core.api.Assertions.assertThat;

import campusloop.application.TradeCredit;
import campusloop.persistence.Database;
import campusloop.persistence.SeedData;
import campusloop.persistence.Sql;
import campusloop.persistence.TradeCreditRepository;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 固定统计时刻并使用隔离数据库，验证信用标签只采纳时间范围内的有效交易证据。
class TradeCreditTest {
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-20T15:00:00Z"), ZoneOffset.UTC);
  private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);
  private static final long MEMBER = 90;
  @TempDir Path directory;

  @Test
  void countsEachSideUsesInclusiveAppointmentWindowAndExcludesUnverifiedEvidence() throws Exception {
    try (var database = new Database(directory.resolve("credit"))) {
      SeedData.initialize(database, CLOCK, true);
      long boundaryOrder = database.transaction(c -> {
        Sql.update(c, """
            INSERT INTO app_user(id,username,display_name,password_hash,avatar_color,campus)
            VALUES(90,'credit_fixture','信用验收','fixture','blue','虎溪校区')
            """);
        var time = OffsetDateTime.ofInstant(CLOCK.instant().minusSeconds(86400), ZoneOffset.ofHours(8));
        long boundary = 0;
        for (int buyer = 1; buyer <= 3; buyer++) {
          long id = order(c, buyer, MEMBER, "COMPLETED", NOW.minusDays(1));
          Sql.update(c, "INSERT INTO trade_feedback(order_id,buyer_id,seller_id,rating,content,created_at,condition_matched)"
              + " VALUES(?,?,?,?,?,?,TRUE)", id, buyer, MEMBER, 5, "成色相符", NOW);
          Sql.update(c, "INSERT INTO order_meeting(order_id,proposer_id,starts_at,place,confirmed,version) VALUES(?,?,?,?,TRUE,2)",
              id, buyer, time, "测试用地点");
          Sql.update(c, "UPDATE trade_order SET pickup_handed_at=? WHERE id=?", time.plusMinutes(buyer == 1 ? -15 : 15), id);
          if (buyer == 3) boundary = id;
        }
        order(c, MEMBER, 1, "COMPLETED", NOW.minusDays(4));
        order(c, 1, MEMBER, "COMPLETED", NOW.minusDays(181));
        order(c, 1, MEMBER, "EXPIRED", NOW.minusDays(2));
        cancel(c, MEMBER, "PERSONAL_CHANGE");
        cancel(c, 1L, "PERSONAL_CHANGE");
        cancel(c, MEMBER, "SCHEDULING");
        cancel(c, null, null);
        return boundary;
      });
      var service = new TradeCredit(new TradeCreditRepository(database), CLOCK);
      var view = service.forMember(MEMBER);
      assertThat(view.seller().completed()).isEqualTo(3);
      assertThat(view.buyer().completed()).isEqualTo(1);
      assertThat(view.buyer().labels()).isEmpty();
      assertThat(view.seller().punctual()).isEqualTo(3);
      assertThat(view.seller().personalCancellations()).isEqualTo(1);
      assertThat(view.seller().otherCancellations()).isEqualTo(3);
      assertThat(view.seller().labels()).extracting(TradeCredit.Label::title)
          .containsExactly("成色描述相符", "预约交接准时", "成交口碑好");

      database.transaction(c -> {
        Sql.update(c, "UPDATE trade_order SET pickup_handed_at=DATEADD('SECOND',1,pickup_handed_at) WHERE id=?", boundaryOrder);
        Sql.update(c, "UPDATE trade_feedback SET visible=FALSE WHERE order_id=?", boundaryOrder);
        return null;
      });
      var revised = service.forMember(MEMBER).seller();
      assertThat(revised.punctual()).isEqualTo(2);
      assertThat(revised.reviews()).isEqualTo(2);
      assertThat(revised.conditionReports()).isEqualTo(2);
      assertThat(revised.average()).isNull();
      assertThat(revised.labels()).isEmpty();
    }
  }

  private static void cancel(Connection c, Long actor, String reason) throws SQLException {
    long id = order(c, 1, MEMBER, "CANCELLED", NOW.minusDays(2));
    Sql.update(c, "UPDATE trade_order SET cancelled_by=?,cancellation_reason=? WHERE id=?", actor, reason, id);
  }

  private static long order(Connection c, long buyer, long seller, String status, LocalDateTime time) throws SQLException {
    return Sql.insert(c, """
        INSERT INTO trade_order(listing_id,buyer_id,seller_id,status,snapshot_title,snapshot_price,snapshot_condition,
          snapshot_defects,snapshot_image,snapshot_campus,snapshot_pickup,content_version,created_at,updated_at)
        VALUES(1,?,?,?,'测试用商品',100,'良好','','','虎溪校区','测试用地点',1,?,?)
        """, buyer, seller, status, time, time);
  }
}
