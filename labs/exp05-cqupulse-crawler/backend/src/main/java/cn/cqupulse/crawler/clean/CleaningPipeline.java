package cn.cqupulse.crawler.clean;

import java.util.List;

/**
 * 五步清洗责任链编排器（GoF 责任链模式 — Pipeline Orchestrator）。
 * 以不可变列表按 {@code XssSanitize → UrlNormalize → ImageCache → MetadataExtract → Fingerprint} 顺序执行，
 * 确保 XSS 净化始终先于链接改写、图片缓存与摘要抽取。
 */
public final class CleaningPipeline {
  private final List<ArticleProcessor> processors;

  public CleaningPipeline(List<ArticleProcessor> processors) {
    this.processors = List.copyOf(processors);
  }

  /** 按序驱动整条责任链完成单篇清洗，返回同一上下文引用。 */
  public CleaningContext execute(CleaningContext context) {
    for (ArticleProcessor processor : processors) {
      processor.process(context);
    }
    return context;
  }

  /** 返回当前生效的阶段名列表，供架构健康检查与管理面板展示。 */
  public List<String> stageNames() {
    return processors.stream().map(ArticleProcessor::name).toList();
  }
}
