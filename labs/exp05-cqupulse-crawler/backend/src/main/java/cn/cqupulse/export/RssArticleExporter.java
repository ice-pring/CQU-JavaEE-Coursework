package cn.cqupulse.export;

import cn.cqupulse.domain.NewsArticle;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 标准 RSS 2.0 订阅源导出策略（{@code format=rss}），供主流 RSS 阅读器直接订阅校内新闻与讲座日程。
 */
public final class RssArticleExporter implements ArticleExporter {
  private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
  // RFC 1123 日期必须绑定 Locale.ENGLISH，防止中文环境下输出中文星期/月份导致阅读器解析失败
  private static final DateTimeFormatter RFC_1123 =
      DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.ENGLISH);

  @Override
  public String format() {
    return "rss";
  }

  @Override
  public String contentType() {
    return "application/rss+xml; charset=UTF-8";
  }

  @Override
  public String fileExtension() {
    return "xml";
  }

  /**
   * 序列化为标准 RSS 2.0 UTF-8 XML 字节数组；
   * 缺失发布时间时回退至构建时间，存在日程时间或地点时自动追加至摘要尾部。
   */
  @Override
  public byte[] export(List<NewsArticle> articles) {
    String buildDate = ZonedDateTime.now(SHANGHAI).format(RFC_1123);
    StringBuilder sb = new StringBuilder(4096);
    sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        .append("<rss version=\"2.0\">\n")
        .append("  <channel>\n")
        .append("    <title>CQU Pulse · 重庆大学校内新闻聚合</title>\n")
        .append("    <link>https://www.cqu.edu.cn/</link>\n")
        .append("    <description>重庆大学官网与新闻网多源合规聚合、跨站去重与学术日程订阅源</description>\n")
        .append("    <language>zh-CN</language>\n")
        .append("    <lastBuildDate>").append(buildDate).append("</lastBuildDate>\n")
        .append("    <generator>CQU Pulse Strategy Export Engine</generator>\n");

    for (NewsArticle a : articles) {
      String pubDate = a.publishedAt() != null
          ? a.publishedAt().atZone(SHANGHAI).format(RFC_1123)
          : buildDate;
      StringBuilder desc = new StringBuilder();
      if (a.summary() != null && !a.summary().isBlank()) {
        desc.append(a.summary());
      }
      if (a.eventTimeText() != null && !a.eventTimeText().isBlank()) {
        desc.append(" | 日程时间：").append(a.eventTimeText());
      }
      if (a.eventLocation() != null && !a.eventLocation().isBlank()) {
        desc.append(" | 地点：").append(a.eventLocation());
      }
      sb.append("    <item>\n")
          .append("      <title>").append(escapeXml(a.title())).append("</title>\n")
          .append("      <link>").append(escapeXml(a.canonicalUrl())).append("</link>\n")
          // 使用规范化原文 URL 作为永久 GUID，保证 RSS 客户端跨次拉取准确去重
          .append("      <guid isPermaLink=\"true\">").append(escapeXml(a.canonicalUrl())).append("</guid>\n")
          .append("      <category>").append(escapeXml(a.channel())).append("</category>\n");
      if (a.author() != null && !a.author().isBlank()) {
        sb.append("      <author>").append(escapeXml(a.author())).append("</author>\n");
      }
      sb.append("      <pubDate>").append(pubDate).append("</pubDate>\n")
          .append("      <description>").append(escapeXml(desc.toString())).append("</description>\n")
          .append("    </item>\n");
    }

    sb.append("  </channel>\n")
        .append("</rss>\n");
    return sb.toString().getBytes(StandardCharsets.UTF_8);
  }

  /**
   * XML 1.0 实体安全转义并剔除非法控制字符，防止网页偶发控制符破坏整份 RSS Feed 解析。
   */
  public static String escapeXml(String raw) {
    if (raw == null) return "";
    StringBuilder out = new StringBuilder(raw.length() + 16);
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c == '&') out.append("&amp;");
      else if (c == '<') out.append("&lt;");
      else if (c == '>') out.append("&gt;");
      else if (c == '"') out.append("&quot;");
      else if (c == '\'') out.append("&apos;");
      // 剥离 0x00~0x1F 中除 \t \n \r 以外的 XML 1.0 禁止控制字符
      else if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') out.append(c);
    }
    return out.toString();
  }
}
