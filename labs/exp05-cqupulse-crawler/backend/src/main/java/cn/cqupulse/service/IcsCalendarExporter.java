package cn.cqupulse.service;

import cn.cqupulse.domain.NewsArticle;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 标准 RFC 5545（iCalendar {@code .ics}）校园日程导出工具类，供单篇日历接口与 {@code IcsArticleExporter} 批量策略复用。
 */
public final class IcsCalendarExporter {
  private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
  private static final DateTimeFormatter ICS_LOCAL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
  /** RFC 5545 {@code DTSTAMP} 要求的 UTC 绝对时间格式 */
  private static final DateTimeFormatter ICS_UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");

  private IcsCalendarExporter() {}

  /** 将单篇含日程的新闻导出为 RFC 5545 {@code .ics} 文本。 */
  public static String exportArticleEvent(NewsArticle article) {
    return exportBatchEvents(java.util.List.of(article));
  }

  /**
   * 批量导出符合 RFC 5545（CRLF 换行）的 {@code VCALENDAR}。
   * 每条 {@code VEVENT} 分配确定性 {@code UID} 防重复导入；缺省开始时间回退至发布时间并默认 2 小时时长。
   */
  public static String exportBatchEvents(java.util.List<NewsArticle> articles) {
    String nowUtc = ZonedDateTime.now(ZoneId.of("UTC")).format(ICS_UTC);
    StringBuilder sb = new StringBuilder();
    sb.append("BEGIN:VCALENDAR\r\n")
        .append("VERSION:2.0\r\n")
        .append("PRODID:-//CQUPulse//Chongqing University Campus News//CN\r\n")
        .append("X-WR-CALNAME:CQU Pulse 重庆大学学术与校园日程\r\n")
        .append("CALSCALE:GREGORIAN\r\n")
        .append("METHOD:PUBLISH\r\n");
    for (NewsArticle article : articles) {
      // 未抽取出明确活动开始时间时回退文章发布时间，并默认 2 小时讲座时长
      LocalDateTime start = article.eventStartAt() != null ? article.eventStartAt() : article.publishedAt();
      LocalDateTime end = start.plusHours(2);
      StringBuilder desc = new StringBuilder();
      if (article.eventSpeaker() != null && !article.eventSpeaker().isBlank()) {
        desc.append("主讲人：").append(article.eventSpeaker()).append("\n");
      }
      if (article.eventTimeText() != null && !article.eventTimeText().isBlank()) {
        desc.append("原始时间说明：").append(article.eventTimeText()).append("\n");
      }
      desc.append("来源：").append(article.sourceName()).append("\n");
      desc.append("原文链接：").append(article.canonicalUrl()).append("\n");
      if (article.summary() != null && !article.summary().isBlank()) {
        desc.append("摘要：").append(article.summary());
      }
      String location = (article.eventLocation() != null && !article.eventLocation().isBlank())
          ? article.eventLocation() : "重庆大学（详见原文）";

      sb.append("BEGIN:VEVENT\r\n")
          // 基于文章主键生成确定性 UID，客户端重复导入时原地更新而非产生重复日程
          .append("UID:cqupulse-article-").append(article.id()).append("@cqu.edu.cn\r\n")
          .append("DTSTAMP:").append(nowUtc).append("\r\n")
          .append("DTSTART;TZID=Asia/Shanghai:").append(start.atZone(SHANGHAI).format(ICS_LOCAL)).append("\r\n")
          .append("DTEND;TZID=Asia/Shanghai:").append(end.atZone(SHANGHAI).format(ICS_LOCAL)).append("\r\n")
          .append("SUMMARY:").append(escapeIcs(article.title())).append("\r\n")
          .append("LOCATION:").append(escapeIcs(location)).append("\r\n")
          .append("DESCRIPTION:").append(escapeIcs(desc.toString())).append("\r\n")
          .append("URL:").append(escapeIcs(article.canonicalUrl())).append("\r\n")
          .append("END:VEVENT\r\n");
    }
    sb.append("END:VCALENDAR\r\n");
    return sb.toString();
  }

  /**
   * 按 RFC 5545 §3.3.11 转义 TEXT 属性：须先转义反斜杠，再处理换行、分号与逗号，防 CRLF 属性注入。
   */
  private static String escapeIcs(String raw) {
    if (raw == null) return "";
    return raw.replace("\\", "\\\\")
        .replace("\r\n", "\\n")
        .replace("\n", "\\n")
        .replace(";", "\\;")
        .replace(",", "\\,");
  }
}
