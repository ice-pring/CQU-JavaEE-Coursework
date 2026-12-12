package cn.cqupulse.crawler.event;

/**
 * 采集事件观察者接口（GoF 观察者模式 — Observer）。
 * 挂载于 {@link CrawlEventBus}，由审计落库、SSE 推流、关键词订阅雷达与 Lucene 索引同步四类监听器按 {@link CrawlEvent#stage()} 各自响应。
 */
public interface CrawlEventListener {
  /** 处理单条采集领域事件；抛出异常将被 {@link CrawlEventBus} 捕获隔离并计入告警指标。 */
  void onEvent(CrawlEvent event);
}
