package cn.cqupulse.crawler.clean;

import cn.cqupulse.search.ChineseTokenizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;

/**
 * 清洗责任链第 4 环：纯文本、摘要、阅读时长、结构化日程及中文分词提取器（GoF 责任链模式 — ConcreteHandler）。
 * 位于 XSS 净化与图片缓存之后、指纹计算之前，负责生成纯文本/分层摘要、从正文正则补抽讲座与截止日程（支撑 ICS 导出），
 * 并通过 {@link ChineseTokenizer} 预生成检索分词串。
 */
public final class MetadataExtractProcessor implements ArticleProcessor {
  /** 匹配中文公文日期时间（日期与时分间允许穿插最多 12 个非数字说明字符，如“（周六）下午”） */
  private static final Pattern CN_DATETIME = Pattern.compile(
      "(20\\d{2})\\s*[年./-]\\s*(\\d{1,2})\\s*[月./-]\\s*(\\d{1,2})\\s*日?(?:[^\\d]{0,12}?(\\d{1,2})\\s*[时点:]\\s*(\\d{1,2})?)?");
  /** 抽取正文中的截止/讲座/活动时间、地点与主讲人短语（截断至首个换行或句末标点） */
  private static final Pattern DEADLINE_PHRASE = Pattern.compile(
      "(?:截止时间|截稿时间|报名截止|讲座时间|报告时间|活动时间|时间)[：: ]\\s*([^\\n。；;]{6,48})");
  private static final Pattern LOCATION_PHRASE = Pattern.compile(
      "(?:讲座地点|报告地点|活动地点|地点)[：: ]\\s*([^\\n。；;]{3,48})");
  private static final Pattern SPEAKER_PHRASE = Pattern.compile(
      "(?:主讲人|报告人)[：: ]\\s*([^\\n。；;]{2,36})");

  private final ChineseTokenizer tokenizer;

  public MetadataExtractProcessor(ChineseTokenizer tokenizer) {
    this.tokenizer = tokenizer;
  }

  @Override
  public String name() {
    return "MetadataExtractProcessor";
  }

  /** 提取纯文本、分层摘要、阅读时长、结构化讲座日程以及预分词检索串。 */
  @Override
  public void process(CleaningContext context) {
    String plain = Jsoup.parseBodyFragment(context.workingHtml()).text()
        .replace('\u00a0', ' ')
        .replaceAll("\\s+", " ")
        .trim();
    context.setPlainText(plain);

    // 摘要优先级：列表页摘要提示（限 180 字） > 正文前 145 字 > 标题兜底
    String summary = context.parsed().summaryHint();
    if (summary == null || summary.isBlank()) {
      summary = plain.length() <= 145 ? plain : plain.substring(0, 145) + "……";
    } else if (summary.length() > 180) {
      summary = summary.substring(0, 180) + "……";
    }
    if (summary.isBlank()) {
      summary = context.parsed().title();
    }
    context.setSummary(summary);

    // 中文平均阅读速度约 420 字/分钟，向上取整至少 1 分钟
    int minutes = Math.max(1, (int) Math.ceil(plain.length() / 420.0));
    context.setReadMinutes(minutes);

    // 仅在解析器未从结构化 DOM 填充时正则补位，避免覆盖更精准的栏目字段
    if (context.eventTimeText() == null || context.eventTimeText().isBlank()) {
      Matcher m = DEADLINE_PHRASE.matcher(plain);
      if (m.find()) {
        context.setEventTimeText(m.group(1).trim());
      }
    }
    if (context.eventLocation() == null || context.eventLocation().isBlank()) {
      Matcher m = LOCATION_PHRASE.matcher(plain);
      if (m.find()) {
        context.setEventLocation(m.group(1).trim());
      }
    }
    if (context.eventSpeaker() == null || context.eventSpeaker().isBlank()) {
      Matcher m = SPEAKER_PHRASE.matcher(plain);
      if (m.find()) {
        context.setEventSpeaker(m.group(1).trim());
      }
    }

    if (context.eventTimeText() != null && !context.eventTimeText().isBlank()) {
      context.setEventStartAt(parseEventDateTime(context.eventTimeText()));
    }

    context.setSearchTokens(tokenizer.joinTokens(context.parsed().title(), plain));
  }

  /**
   * 解析中文活动/讲座时间短语为 {@link LocalDateTime}（无合法日期返回 {@code null}）；
   * 省略具体时分时默认补全为高校讲座常见的 {@code 14:30}，便于 ICS 导入。
   */
  public static LocalDateTime parseEventDateTime(String text) {
    if (text == null || text.isBlank()) return null;
    Matcher m = CN_DATETIME.matcher(text);
    if (!m.find()) return null;
    try {
      int year = Integer.parseInt(m.group(1));
      int month = Integer.parseInt(m.group(2));
      int day = Integer.parseInt(m.group(3));
      int hour = m.group(4) != null ? Math.min(23, Integer.parseInt(m.group(4))) : 14;
      int min = m.group(5) != null ? Math.min(59, Integer.parseInt(m.group(5))) : 30;
      return LocalDate.of(year, month, day).atTime(hour, min);
    } catch (Exception ignored) {
      return null;
    }
  }
}
