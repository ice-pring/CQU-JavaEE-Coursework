package cn.cqupulse.service;

import cn.cqupulse.domain.NewsArticle;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新闻数据 CSV / JSON 序列化导出服务（供 {@code CsvArticleExporter} 与 {@code JsonArticleExporter} 委托）。
 * 内置 UTF-8 BOM 兼容与 OWASP 电子表格公式注入（CSV Injection）防护。
 */
public final class ArticleExportService {
  /** UTF-8 BOM（EF BB BF），避免 Windows 中文 Excel 双击打开时误按 GBK 解码乱码 */
  private static final byte[] UTF8_BOM = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
  private final ObjectMapper mapper;

  public ArticleExportService() {
    this.mapper = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        // 输出标准可读 ISO-8601 字符串，而非时间数组/时间戳
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .enable(SerializationFeature.INDENT_OUTPUT);
  }

  /** 导出符合 RFC 4180、带 UTF-8 BOM 头与 CRLF 行尾的安全 CSV 字节数组。 */
  public byte[] exportCsv(List<NewsArticle> articles) {
    StringBuilder sb = new StringBuilder();
    sb.append("编号,频道,来源,标题,作者,发布时间,阅读分钟,附件数,跨站合并数,日程时间,日程地点,原文链接\r\n");
    for (NewsArticle a : articles) {
      sb.append(csvCell(String.valueOf(a.id()))).append(',')
          .append(csvCell(a.channel())).append(',')
          .append(csvCell(a.sourceName())).append(',')
          .append(csvCell(a.title())).append(',')
          .append(csvCell(a.author())).append(',')
          .append(csvCell(a.publishedAt() == null ? "" : a.publishedAt().toString().replace('T', ' '))).append(',')
          .append(csvCell(String.valueOf(a.readMinutes()))).append(',')
          .append(csvCell(String.valueOf(a.attachmentCount()))).append(',')
          .append(csvCell(String.valueOf(a.aliasCount()))).append(',')
          .append(csvCell(a.eventTimeText())).append(',')
          .append(csvCell(a.eventLocation())).append(',')
          .append(csvCell(a.canonicalUrl())).append("\r\n");
    }
    byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
    // 拼接 UTF-8 BOM 前缀，避免 Excel 按本地默认编码乱码
    byte[] out = new byte[UTF8_BOM.length + body.length];
    System.arraycopy(UTF8_BOM, 0, out, 0, UTF8_BOM.length);
    System.arraycopy(body, 0, out, UTF8_BOM.length, body.length);
    return out;
  }

  /**
   * 导出结构化 JSON（含 {@code count} 与 {@code articles}）。
   * 显式白名单投影以保序并剔除 {@code rawHtmlSample}、{@code searchTokens} 等内部大字段。
   */
  public byte[] exportJson(List<NewsArticle> articles) {
    List<Map<String, Object>> rows = articles.stream().map(a -> {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", a.id());
      m.put("channel", a.channel());
      m.put("sourceName", a.sourceName());
      m.put("host", a.host());
      m.put("title", a.title());
      m.put("author", a.author());
      m.put("publishedAt", a.publishedAt());
      m.put("summary", a.summary());
      m.put("readMinutes", a.readMinutes());
      m.put("eventSpeaker", a.eventSpeaker());
      m.put("eventTimeText", a.eventTimeText());
      m.put("eventLocation", a.eventLocation());
      m.put("attachmentCount", a.attachmentCount());
      m.put("aliasCount", a.aliasCount());
      m.put("canonicalUrl", a.canonicalUrl());
      return m;
    }).toList();
    try {
      return mapper.writeValueAsBytes(Map.of("count", rows.size(), "articles", rows));
    } catch (Exception ex) {
      throw new IllegalStateException("JSON 导出失败", ex);
    }
  }

  /**
   * 单元格安全编码：折叠换行、防电子表格公式注入（OWASP CSV Injection）并按 RFC 4180 转义双引号。
   */
  public static String csvCell(String raw) {
    if (raw == null) return "\"\"";
    String s = raw.replace("\r\n", " ").replace("\n", " ").trim();
    if (!s.isEmpty()) {
      char first = s.charAt(0);
      // 首字符为公式/DDE 触发符时前置单引号，强制 Excel/LibreOffice 按纯文本解析
      if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
        s = "'" + s;
      }
    }
    return "\"" + s.replace("\"", "\"\"") + "\"";
  }
}
