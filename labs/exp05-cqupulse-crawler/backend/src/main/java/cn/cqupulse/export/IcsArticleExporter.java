package cn.cqupulse.export;

import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.service.IcsCalendarExporter;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * RFC 5545（{@code .ics}）批量校园日程导出策略（{@code format=ics}），委托 {@link IcsCalendarExporter} 生成多条 {@code VEVENT}。
 */
public final class IcsArticleExporter implements ArticleExporter {

  @Override
  public String format() {
    return "ics";
  }

  @Override
  public String contentType() {
    return "text/calendar; charset=UTF-8";
  }

  @Override
  public String fileExtension() {
    return "ics";
  }

  @Override
  public byte[] export(List<NewsArticle> articles) {
    return IcsCalendarExporter.exportBatchEvents(articles).getBytes(StandardCharsets.UTF_8);
  }
}
