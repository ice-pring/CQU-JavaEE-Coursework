package cn.cqupulse.export;

import cn.cqupulse.domain.NewsArticle;
import java.util.List;

/**
 * 新闻数据多格式导出策略接口（GoF Strategy 模式）。
 * 配合 {@link ArticleExporterRegistry} 遵循开闭原则（OCP），扩展新格式仅需注册实现类。
 */
public interface ArticleExporter {

  /** 小写格式路由键（如 {@code csv}、{@code json}、{@code ics}、{@code rss}）。 */
  String format();

  String contentType();

  /** 下载文件扩展名（不含前导点号）。 */
  String fileExtension();

  /** 将新闻集合序列化为 UTF-8 字节数组。 */
  byte[] export(List<NewsArticle> articles);
}
