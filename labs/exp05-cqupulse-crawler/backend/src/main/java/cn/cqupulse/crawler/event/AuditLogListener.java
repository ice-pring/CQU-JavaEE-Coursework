package cn.cqupulse.crawler.event;

import cn.cqupulse.persistence.JobRepository;

/**
 * 全量审计日志落库观察者（GoF 观察者模式 — ConcreteObserver）：将所有采集、合规拦截与异常事件追加写入 {@code crawl_log} 表。
 */
public final class AuditLogListener implements CrawlEventListener {
  private final JobRepository jobRepository;

  public AuditLogListener(JobRepository jobRepository) {
    this.jobRepository = jobRepository;
  }

  @Override
  public void onEvent(CrawlEvent event) {
    jobRepository.appendLog(
        event.jobId(),
        event.sourceCode(),
        event.level(),
        event.stage(),
        event.targetUrl(),
        event.message(),
        event.timestamp());
  }
}
