package cn.cqupulse.crawler.event;

import java.time.LocalDateTime;

/**
 * 爬虫生命周期不可变领域事件，经 {@link CrawlEventBus} 同步广播给审计、SSE 推流、订阅雷达与 Lucene 索引观察者。
 *
 * @param jobId     关联采集任务 ID（非任务上下文的合规测试事件可为 {@code null}）
 * @param targetUrl 目标 URL；{@code ARTICLE_INSERTED}/{@code ARTICLE_UPDATED} 阶段约定承载文章主键 ID 字符串
 */
public record CrawlEvent(
    Long jobId,
    String sourceCode,
    String level,
    String stage,
    String targetUrl,
    String message,
    LocalDateTime timestamp) {

  /** 使用当前系统时间构造领域事件。 */
  public static CrawlEvent of(Long jobId, String sourceCode, String level, String stage,
      String targetUrl, String message) {
    return new CrawlEvent(jobId, sourceCode, level, stage, targetUrl, message, LocalDateTime.now());
  }
}
