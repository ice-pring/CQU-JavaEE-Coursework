package campusloop.jobs;

// 安全检查点的业务停止结果，与生成故障分别落库。
public final class JobStopped extends RuntimeException {
  private static final long serialVersionUID = 1L;
  private final JobStatus status;

  public JobStopped(JobStatus status, String message) {
    super(message);
    this.status = status;
  }

  public JobStatus status() {
    return status;
  }
}
