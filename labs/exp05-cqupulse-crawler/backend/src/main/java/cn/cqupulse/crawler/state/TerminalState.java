package cn.cqupulse.crawler.state;

/**
 * 不可逆终态通用实现（GoF 状态模式 — ConcreteState: Terminal），复用于全部五类终态并无条件拒绝二次迁移以防篡改审计记录。
 */
public final class TerminalState implements CrawlJobState {
  private final String name;

  public TerminalState(String name) {
    this.name = name;
  }

  @Override
  public String name() { return name; }

  @Override
  public boolean isTerminal() { return true; }

  @Override
  public CrawlJobStatus transitionTo(CrawlJobStatus target) {
    throw new IllegalStateException("终态任务不允许再次迁移: " + name + " -> " + target);
  }
}
