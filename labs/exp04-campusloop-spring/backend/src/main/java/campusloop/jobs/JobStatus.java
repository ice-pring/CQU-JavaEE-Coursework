package campusloop.jobs;

// 任务状态反映持久化阶段；取消标记在工作线程的安全检查点受理。
public enum JobStatus {
  QUEUED("等待处理", false),
  RUNNING("正在生成", false),
  PUBLISHING("正在发布", false),
  VERIFYING("结果待核验", false),
  SUCCEEDED("已完成", true),
  CANCELLED("已取消", true),
  FAILED("生成失败", true),
  STALE("读取范围已变化", true),
  INTERRUPTED("执行已中断", true),
  CORRUPT("文件校验未通过", true);
  private final String label;
  private final boolean terminal;

  JobStatus(String label, boolean terminal) {
    this.label = label;
    this.terminal = terminal;
  }

  public String getLabel() {
    return label;
  }

  public boolean isTerminal() {
    return terminal;
  }

  public boolean cancellable() {
    return this == QUEUED || this == RUNNING || this == PUBLISHING || this == VERIFYING;
  }
}
