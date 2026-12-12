package cn.cqupulse.crawler.clean;

/**
 * 文章清洗处理器接口（GoF 责任链模式 — Handler）。
 * 由 {@link CleaningPipeline} 按安全顺序编排执行：XSS 净化 → URL 规范化与附件提取 → 图片防盗链缓存 → 元数据与日程抽取 → 指纹计算。
 */
public interface ArticleProcessor {
  /** 返回处理器唯一阶段名，用于监控展示与日志追踪。 */
  String name();

  /** 在共享上下文上原地执行本阶段加工并写回结果。 */
  void process(CleaningContext context);
}
