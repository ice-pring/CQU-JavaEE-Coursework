package cn.cqupulse.export;

import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.service.ArticleExportService;
import java.util.List;

/**
 * 安全 CSV 导出策略（{@code format=csv}），委托 {@link ArticleExportService} 生成带 UTF-8 BOM 且防公式注入的 RFC 4180 文本。
 */
public final class CsvArticleExporter implements ArticleExporter {
  private final ArticleExportService delegate;

  public CsvArticleExporter(ArticleExportService delegate) {
    this.delegate = delegate;
  }

  @Override
  public String format() {
    return "csv";
  }

  @Override
  public String contentType() {
    return "text/csv; charset=UTF-8";
  }

  @Override
  public String fileExtension() {
    return "csv";
  }

  @Override
  public byte[] export(List<NewsArticle> articles) {
    return delegate.exportCsv(articles);
  }
}
