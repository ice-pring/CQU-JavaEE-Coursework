package cn.cqupulse.crawler.state;

/**
 * 采集任务状态接口（GoF 状态模式 — State）。
 * 将生命周期迁移规则分散封装到 {@link QueuedState}、{@link RunningState} 与 {@link TerminalState}，防止跳步完成或篡改已归档终态。
 */
public interface CrawlJobState {
  /** 返回与 {@link CrawlJobStatus#name()} 对齐的状态名。 */
  String name();

  /** 是否为不可逆终态。 */
  boolean isTerminal();

  /** 校验向 {@code target} 的迁移合法性；非法时抛出 {@link IllegalStateException}。 */
  CrawlJobStatus transitionTo(CrawlJobStatus target);
}
