package campusloop.application;

import campusloop.persistence.TradeCreditRepository;
import campusloop.persistence.TradeCreditRepository.Evidence;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public final class TradeCredit {
  private static final int WINDOW_DAYS = 180;
  private static final int MIN_SAMPLE = 3;

  public record Label(String title, String basis) {}

  public record Side(long completed, long reviews, BigDecimal average, long conditionReports, long conditionMatches,
      long appointments, long punctual, long personalCancellations, long otherCancellations, List<Label> labels) {}

  public record View(int windowDays, Side seller, Side buyer) {}

  private final TradeCreditRepository repository;
  private final Clock clock;

  public TradeCredit(TradeCreditRepository repository, Clock clock) {
    this.repository = repository;
    this.clock = clock;
  }

  public View forMember(long member) {
    // 买卖两个角色使用同一时刻划定180天窗口，按订单终态更新时间计入。
    var now = LocalDateTime.now(clock);
    var history = repository.history(member, now.minusDays(WINDOW_DAYS), now);
    return new View(WINDOW_DAYS, summarize(history.seller()), summarize(history.buyer()));
  }

  static Side summarize(Evidence e) {
    var labels = new ArrayList<Label>();
    // 至少有三位不同交易对象参与该维度，减少单一熟人反复交易推高标签的机会。
    if (e.conditionPeers() >= MIN_SAMPLE && atLeastNinetyPercent(e.conditionMatches(), e.conditionReports()))
      labels.add(new Label("成色描述相符", e.conditionMatches() + " / " + e.conditionReports() + " 笔买家反馈成色相符"));
    if (e.pickupPeers() >= MIN_SAMPLE && atLeastNinetyPercent(e.punctual(), e.appointments()))
      labels.add(new Label("预约交接准时", e.punctual() + " / " + e.appointments() + " 笔自提在预约前后15分钟核码"));
    // 达到样本门槛后才公开均分；标签按原始均分计算，四舍五入只用于展示。
    BigDecimal average = e.reviewers() < MIN_SAMPLE ? null
        : BigDecimal.valueOf(e.score()).setScale(1, RoundingMode.HALF_UP);
    if (average != null && e.score() >= 4.5)
      labels.add(new Label("成交口碑好", e.reviewers() + " 位交易对象评分，平均 " + average + " / 5"));
    // 履约比例只计成交和本人主动声明的计划变更，其余取消作为独立计数展示。
    if (e.partners() >= MIN_SAMPLE && atLeastNinetyPercent(e.completed(), e.completed() + e.personalCancellations()))
      labels.add(new Label("履约记录稳定", "完成 " + e.completed() + " 笔，主动因个人计划变更取消 " + e.personalCancellations() + " 笔"));
    return new Side(e.completed(), e.reviews(), average, e.conditionReports(), e.conditionMatches(),
        e.appointments(), e.punctual(), e.personalCancellations(), e.otherCancellations(), List.copyOf(labels));
  }

  // 以整数交叉比较比例，避免临界值因浮点舍入跨过标签阈值。
  private static boolean atLeastNinetyPercent(long successes, long samples) {
    // 用未达标笔数与总笔数的十分之一比较，保留90%临界值。
    return samples > 0 && samples - successes <= samples / 10;
  }
}
