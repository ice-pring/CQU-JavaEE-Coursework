package cn.cqupulse.crawler.parse;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

/**
 * 重庆大学新闻网（{@code news.cqu.edu.cn}）独立 CMS 解析策略（GoF 策略模式 — ConcreteStrategy）。
 * 支持三源日期回退（详情元信息 → {@code .rmdate[date]} → URL 归档路径）、学术讲座结构化三元组抽取、
 * 列表 DOM 漂移兜底扫描，以及 {@code .acontent} 纯净正文隔离（剥离推荐/导航块防污染分词与 SimHash）。
 */
public final class CQUNewsPortalParser implements SiteParser {
  /** 从新闻网归档 URL（/content/yyyy/MM/dd/）提取发布日期 */
  private static final Pattern URL_DATE = Pattern.compile("/content/(20\\d{2})/(\\d{2})/(\\d{2})/");

  @Override
  public String parserCode() {
    return "CQU_NEWS";
  }

  @Override
  public String description() {
    return "重庆大学新闻网 (news.cqu.edu.cn) 独立 CMS 与学术预告解析器";
  }

  /** 解析新闻网列表页；对学术讲座栏目同步抽取结构化三元组，标准卡片未命中时降级全页归档链接兜底。 */
  @Override
  public List<ParsedListItem> parseList(String listUrl, String html, int maxItems) {
    Document doc = Jsoup.parse(html, listUrl);
    Map<String, ParsedListItem> unique = new LinkedHashMap<>();

    Elements items = doc.select(".container.newslist .lists .item, .lists .item");
    for (Element item : items) {
      if (unique.size() >= maxItems) break;
      Element link = item.selectFirst(".title a[href*=/archives/], a[href*=/content/]");
      if (link == null) continue;
      String absUrl = CQUMainSiteParser.normalizeUrl(link.absUrl("href"));
      if (absUrl.isEmpty() || unique.containsKey(absUrl)) continue;

      String title = link.text().replaceAll("\\s+", " ").trim();
      if (title.length() < 4) continue;

      // 日期提取：先读新闻网专用 .rmdate[date] 属性，缺失时回退至 URL 归档日期路径
      String dateText = "";
      Element rmDate = item.selectFirst(".rmdate[date]");
      if (rmDate != null) {
        dateText = rmDate.attr("date").trim();
      }
      if (dateText.isEmpty()) {
        Matcher um = URL_DATE.matcher(absUrl);
        if (um.find()) {
          dateText = um.group(1) + "-" + um.group(2) + "-" + um.group(3);
        }
      }

      String excerpt = textOf(item.selectFirst(".abstract"));
      String cover = null;
      Element img = item.selectFirst(".media img[src]");
      if (img != null) {
        String src = img.absUrl("src");
        if (!src.isBlank() && !src.contains("blank.png") && !src.contains("logo")) {
          cover = src;
        }
      }

      // 学术讲座预告列表页结构化提取主讲人、时间、地点，并在缺少 .abstract 时拼装为可读卡片摘要
      String speaker = null;
      String lecTime = null;
      String lecLoc = null;
      Elements minfoPs = item.select(".minfo p");
      for (Element p : minfoPs) {
        String line = p.text().replaceAll("\\s+", " ").trim();
        if (line.contains("主讲人")) speaker = afterColon(line);
        else if (line.contains("时间")) lecTime = afterColon(line);
        else if (line.contains("地点")) lecLoc = afterColon(line);
      }
      if (excerpt.isEmpty() && (speaker != null || lecLoc != null)) {
        StringBuilder sb = new StringBuilder();
        if (speaker != null) sb.append("主讲人：").append(speaker).append("；");
        if (lecTime != null) sb.append("时间：").append(lecTime).append("；");
        if (lecLoc != null) sb.append("地点：").append(lecLoc);
        excerpt = sb.toString();
      }

      unique.put(absUrl, new ParsedListItem(absUrl, title, dateText, excerpt, cover, speaker, lecTime, lecLoc));
    }

    // 兜底：若页面改版或为首页样式，回退扫描 /archives/.../content/ 链接
    if (unique.isEmpty()) {
      for (Element a : doc.select("a[href*=/archives/][href*=/content/]")) {
        if (unique.size() >= maxItems) break;
        String absUrl = CQUMainSiteParser.normalizeUrl(a.absUrl("href"));
        String title = a.text().replaceAll("\\s+", " ").trim();
        if (absUrl.isEmpty() || title.length() < 6 || unique.containsKey(absUrl)) continue;
        String dt = "";
        Matcher um = URL_DATE.matcher(absUrl);
        if (um.find()) dt = um.group(1) + "-" + um.group(2) + "-" + um.group(3);
        unique.put(absUrl, new ParsedListItem(absUrl, title, dt, "", null, null, null, null));
      }
    }
    return new ArrayList<>(unique.values());
  }

  /** 解析新闻网详情页，结合列表提示执行三源日期回退、讲座短行补抽与纯净正文隔离。 */
  @Override
  public ParsedArticle parseDetail(String detailUrl, String html, ParsedListItem hint) {
    Document doc = Jsoup.parse(html, detailUrl);
    String title = firstNonBlank(
        textOf(doc.selectFirst("h1.dtitle, .container.detail h1, .detail h1, h1")),
        hint == null ? "" : hint.title(),
        doc.title().split(" - ")[0].trim());

    String metaText = textOf(doc.selectFirst(".dinfo, .dinfoa, .dinfob, .authora"));
    String urlDate = "";
    Matcher um = URL_DATE.matcher(detailUrl);
    if (um.find()) urlDate = um.group(1) + "-" + um.group(2) + "-" + um.group(3);

    LocalDateTime publishedAt = CQUMainSiteParser.parseDateTime(metaText,
        firstNonBlank(hint == null ? "" : hint.dateText(), urlDate));

    String author = extractAuthor(doc);

    // 提取学术讲座详情页的结构化时间/地点/主讲人（仅扫描长度 <= 140 的短信息行，避免正文长段落误匹配）
    String eventTime = hint != null ? hint.lectureTimeText() : null;
    String eventLoc = hint != null ? hint.lectureLocation() : null;
    String eventSpeaker = hint != null ? hint.lectureSpeaker() : null;
    for (Element p : doc.select(".dinfo p, .acontent p")) {
      String line = p.text().replaceAll("\\s+", " ").trim();
      if (line.length() > 140) continue;
      if (eventTime == null && (line.startsWith("时间") || line.startsWith("讲座时间") || line.startsWith("报告时间"))) {
        eventTime = afterColon(line);
      } else if (eventLoc == null && (line.startsWith("地点") || line.startsWith("讲座地点") || line.startsWith("报告地点"))) {
        eventLoc = afterColon(line);
      } else if (eventSpeaker == null && (line.startsWith("主讲人") || line.startsWith("报告人"))) {
        eventSpeaker = afterColon(line);
      }
    }

    // 按优先级逐个定位纯正文容器 .acontent，避免联合选择器误选中包含面包屑和元信息的祖先 .content
    Element contentEl = firstMatch(doc, ".acontent", ".container.detail .content");
    String rawContentHtml = "";
    if (contentEl != null) {
      // 克隆容器并剔除页内导航、署名、相关阅读等非正文干扰块，确保正文与 SimHash 指纹纯净
      Element clone = contentEl.clone();
      clone.select(".dnav, .dtitle, .dinfo, .dinfoa, .dinfob, .authora, .rnews, .rlinks").remove();
      rawContentHtml = clone.html();
    }

    // 列表页无封面图时回退正文首张有效图片（过滤空白占位与 logo）
    String cover = hint != null ? hint.coverImageUrl() : null;
    if ((cover == null || cover.isBlank()) && contentEl != null) {
      Element firstImg = contentEl.selectFirst("img[src]");
      if (firstImg != null) {
        String src = firstImg.absUrl("src");
        if (!src.contains("blank.png") && !src.contains("logo")) {
          cover = src;
        }
      }
    }

    return new ParsedArticle(
        CQUMainSiteParser.normalizeUrl(detailUrl),
        title,
        author,
        publishedAt,
        rawContentHtml,
        cover,
        hint == null ? "" : hint.excerpt(),
        eventTime,
        eventLoc,
        eventSpeaker);
  }

  /**
   * 抽取新闻网多行元信息中的文字记者/作者/供稿单位，并截断同行紧随的“日期/时间/阅读/摄影”尾部杂项。
   */
  private static String extractAuthor(Document doc) {
    for (Element p : doc.select(".dinfoa p, .authora, .dinfoa, .dinfob")) {
      String text = p.text().replaceAll("\\s+", " ").trim();
      Matcher m = Pattern.compile("(?:文字|作者|来源|供稿|编辑)\\s*[：:]\\s*([^\\n|｜/]{2,36})").matcher(text);
      if (m.find()) {
        String candidate = m.group(1).replaceAll("(?:日期|时间|阅读|摄影)\\s*[：:].*$", "").trim();
        if (candidate.length() >= 2) return candidate;
      }
    }
    return "重庆大学新闻网";
  }

  /** 按声明优先级逐个尝试选择器，确保精准容器优先于宽泛容器 */
  private static Element firstMatch(Document doc, String... selectors) {
    for (String selector : selectors) {
      Element el = doc.selectFirst(selector);
      if (el != null) return el;
    }
    return null;
  }

  /** 提取中英文冒号后的字段值，空串统一归一为 {@code null} */
  private static String afterColon(String line) {
    int idx = line.indexOf('：');
    if (idx < 0) idx = line.indexOf(':');
    if (idx < 0 || idx + 1 >= line.length()) return null;
    String val = line.substring(idx + 1).trim();
    return val.isEmpty() ? null : val;
  }

  private static String textOf(Element el) {
    return el == null ? "" : el.text().replaceAll("\\s+", " ").trim();
  }

  private static String firstNonBlank(String... values) {
    for (String v : values) {
      if (v != null && !v.isBlank()) return v.trim();
    }
    return "";
  }
}
