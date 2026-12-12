package cn.cqupulse.crawler.state;

/**
 * 运行中活跃态（GoF 状态模式 — ConcreteState: RUNNING），仅允许收敛至五大终态，禁止回退或重复启动。
 */
public final class RunningState implements CrawlJobState {
  @Override
  public String name() { return "RUNNING"; }

  @Override
  public boolean isTerminal() { return false; }

  @Override
  public CrawlJobStatus transitionTo(CrawlJobStatus target) {
    if (target == CrawlJobStatus.SUCCEEDED
        || target == CrawlJobStatus.PARTIAL_FAILED
        || target == CrawlJobStatus.FAILED
        || target == CrawlJobStatus.BLOCKED_BY_POLICY
        || target == CrawlJobStatus.CANCELLED) {
      return target;
    }
    throw new IllegalStateException("非法任务状态迁移: RUNNING -> " + target);
  }
}
