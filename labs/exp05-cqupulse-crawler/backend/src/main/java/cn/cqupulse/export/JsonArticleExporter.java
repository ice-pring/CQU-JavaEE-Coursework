package cn.cqupulse.export;

import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.service.ArticleExportService;
import java.util.List;

/**
 * 结构化 JSON 导出策略（{@code format=json}），委托 {@link ArticleExportService} 输出 ISO-8601 时间与缩进排版 JSON。
 */
public final class JsonArticleExporter implements ArticleExporter {
  private final ArticleExportService delegate;

  public JsonArticleExporter(ArticleExportService delegate) {
    this.delegate = delegate;
  }

  @Override
  public String format() {
    return "json";
  }

  @Override
  public String contentType() {
    return "application/json; charset=UTF-8";
  }

  @Override
  public String fileExtension() {
    return "json";
  }

  @Override
  public byte[] export(List<NewsArticle> articles) {
    return delegate.exportJson(articles);
  }
}
