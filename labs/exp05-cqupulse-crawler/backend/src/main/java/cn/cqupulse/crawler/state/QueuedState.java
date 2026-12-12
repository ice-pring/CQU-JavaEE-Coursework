package cn.cqupulse.crawler.state;

/**
 * 待执行初始态（GoF 状态模式 — ConcreteState: QUEUED），仅允许迁移至 {@code RUNNING} 或 {@code CANCELLED}，禁止跳步终结。
 */
public final class QueuedState implements CrawlJobState {
  @Override
  public String name() { return "QUEUED"; }

  @Override
  public boolean isTerminal() { return false; }

  @Override
  public CrawlJobStatus transitionTo(CrawlJobStatus target) {
    if (target == CrawlJobStatus.RUNNING || target == CrawlJobStatus.CANCELLED) {
      return target;
    }
    throw new IllegalStateException("非法任务状态迁移: QUEUED -> " + target);
  }
}
