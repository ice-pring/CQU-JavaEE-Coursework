package cn.cqupulse.crawler.state;

/**
 * 采集任务生命周期状态枚举（GoF 状态模式 — Context 委托门面），将迁移约束委托给无状态 {@link CrawlJobState}。
 * 合法 DAG：{@code QUEUED → RUNNING → SUCCEEDED | PARTIAL_FAILED | FAILED | BLOCKED_BY_POLICY | CANCELLED}（{@code QUEUED} 亦可直接 {@code CANCELLED}）。
 */
public enum CrawlJobStatus {
  QUEUED(new QueuedState()),
  RUNNING(new RunningState()),
  SUCCEEDED(new TerminalState("SUCCEEDED")),
  /** 部分文章失败、解析健康度 < 70% 或 DOM 漂移告警 */
  PARTIAL_FAILED(new TerminalState("PARTIAL_FAILED")),
  FAILED(new TerminalState("FAILED")),
  /** 被 SSRF 白名单或 robots.txt 合规守卫主动阻断 */
  BLOCKED_BY_POLICY(new TerminalState("BLOCKED_BY_POLICY")),
  CANCELLED(new TerminalState("CANCELLED"));

  private final CrawlJobState state;

  CrawlJobStatus(CrawlJobState state) {
    this.state = state;
  }

  public CrawlJobState state() {
    return state;
  }

  /** 校验并迁移至目标状态，非法迁移抛出 {@link IllegalStateException}。 */
  public CrawlJobStatus transitionTo(CrawlJobStatus target) {
    return state.transitionTo(target);
  }

  public boolean isTerminal() {
    return state.isTerminal();
  }
}
