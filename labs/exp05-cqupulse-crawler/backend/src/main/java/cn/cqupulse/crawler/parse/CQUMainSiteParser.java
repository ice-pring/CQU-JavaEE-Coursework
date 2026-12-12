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
 * 重庆大学官网主站（{@code www.cqu.edu.cn}，博达 VSB 站群）解析策略（GoF 策略模式 — ConcreteStrategy）。
 * 依 VSB {@code /info/{treeId}/{newsId}.htm} 路径过滤导航杂项，优先读取 {@code title} 属性防截断，
 * 并通过 {@link #firstMatch} 按精确优先级选定正文容器（XSS 净化统一交由下游清洗责任链）。
 */
public final class CQUMainSiteParser implements SiteParser {
  /** 兼容点号、斜杠、连字符与中文年月分隔符的通用日期正则 */
  private static final Pattern DATE_PATTERN = Pattern.compile("(20\\d{2})[.\\-/年](\\d{1,2})[.\\-/月](\\d{1,2})");

  @Override
  public String parserCode() {
    return "CQU_MAIN";
  }

  @Override
  public String description() {
    return "重庆大学官网 (www.cqu.edu.cn) VSB 站群解析器";
  }

  /** 解析主站栏目列表页，按首次出现顺序去重并过滤导航杂项。 */
  @Override
  public List<ParsedListItem> parseList(String listUrl, String html, int maxItems) {
    Document doc = Jsoup.parse(html, listUrl);
    Map<String, ParsedListItem> unique = new LinkedHashMap<>();

    // 优先匹配重大新闻、科研动态、通知公告中的标准列表容器，最后以泛化 a[href*=info/] 兜底兼容微调模板
    Elements anchors = doc.select(
        "ul.z-imNewsU1 li a[href*=info/], ul.z-imNewsU2 li a[href*=info/], "
            + "ul.jl-list1 li a[href*=info/], .z-imNews1 a[href*=info/], a[href*=info/]");
    for (Element a : anchors) {
      if (unique.size() >= maxItems) break;
      String absUrl = normalizeUrl(a.absUrl("href"));
      if (absUrl.isEmpty() || !absUrl.contains("/info/") || unique.containsKey(absUrl)) continue;

      String title = extractListTitle(a);
      // 过短文本多为“更多”“详情”等辅助按钮，过滤以防污染候选集
      if (title.length() < 5) continue;

      // 日期可能位于 <a> 内部，也可能位于兄弟节点（父级 <li> 下的 .date）
      String dateText = "";
      Element dateEl = a.selectFirst(".date");
      if (dateEl == null && a.parent() != null) {
        dateEl = a.parent().selectFirst(".date");
      }
      if (dateEl != null) {
        dateText = extractFirstDate(dateEl.text());
      }
      if (dateText.isEmpty()) {
        dateText = extractFirstDate(a.text());
      }

      // 提取封面缩略图，过滤站点 logo 与空白占位图
      String cover = null;
      Element img = a.selectFirst("img[src]");
      if (img != null) {
        String src = img.absUrl("src");
        if (!src.isBlank() && !src.contains("logo") && !src.contains("blank")) {
          cover = src;
        }
      }

      String excerpt = "";
      Element absEl = a.selectFirst(".txt, .desc, p");
      if (absEl != null && !absEl.text().equals(title)) {
        excerpt = absEl.text().trim();
      }
      unique.put(absUrl, new ParsedListItem(absUrl, title, dateText, excerpt, cover, null, null, null));
    }
    return new ArrayList<>(unique.values());
  }

  /** 解析主站 VSB 详情页，逐级回退提取标题、发布时间、作者、原始正文与封面图。 */
  @Override
  public ParsedArticle parseDetail(String detailUrl, String html, ParsedListItem hint) {
    Document doc = Jsoup.parse(html, detailUrl);
    // 标题优先级：详情页主标题 > 列表页透传标题 > 页面 <title> 去除站点后缀
    String title = firstNonBlank(
        textOf(firstMatch(doc, ".z-detail1 .hd h1", "h1.tit", ".z-detail1 h1", "h1")),
        hint == null ? "" : hint.title(),
        doc.title().replace("-重庆大学", "").trim());

    String infoText = textOf(firstMatch(doc, ".z-detail1 .info", ".hd .info", ".info"));
    LocalDateTime publishedAt = parseDateTime(infoText, hint == null ? "" : hint.dateText());

    String author = extractAuthor(infoText);

    // 按精确优先级逐个选择正文容器，避免 CSS 联合选择器命中外层祖先节点；脚本净化统一交由 XssSanitizeProcessor 负责
    Element contentEl = firstMatch(doc, "#vsb_content", "#vsb_content_2", ".v_news_content", ".z-detail1 .cont");
    String rawContentHtml = "";
    if (contentEl != null) {
      // 克隆后再移除头部重复信息，避免修改原 Document 影响后续封面首图查找
      Element clone = contentEl.clone();
      clone.select(".hd, .info").remove();
      rawContentHtml = clone.html();
    }

    // 封面图回退策略：若列表页无缩略图，则采用正文中的第一张有效图片
    String cover = hint != null ? hint.coverImageUrl() : null;
    if ((cover == null || cover.isBlank()) && contentEl != null) {
      Element firstImg = contentEl.selectFirst("img[src]");
      if (firstImg != null) {
        cover = firstImg.absUrl("src");
      }
    }

    return new ParsedArticle(
        normalizeUrl(detailUrl),
        title,
        author,
        publishedAt,
        rawContentHtml,
        cover,
        hint == null ? "" : hint.excerpt(),
        null,
        null,
        null);
  }

  /** 优先读取标题节点或链接的 {@code title} 属性，避免列表 CSS 省略号截断。 */
  private static String extractListTitle(Element a) {
    Element tit = a.selectFirst("h4.tit, .tit, h3, h4");
    String candidate = "";
    if (tit != null) {
      String attrTitle = tit.attr("title").trim();
      candidate = !attrTitle.isEmpty() ? attrTitle : tit.text().trim();
    }
    if (candidate.isEmpty()) {
      String attrTitle = a.attr("title").trim();
      candidate = !attrTitle.isEmpty() ? attrTitle : a.text().trim();
    }
    return candidate.replaceAll("\\s+", " ").trim();
  }

  /** 从元信息行提取“来源/作者/供稿”，未命中时回退“重庆大学官网”。 */
  private static String extractAuthor(String infoText) {
    if (infoText == null || infoText.isBlank()) return "重庆大学官网";
    Matcher m = Pattern.compile("(?:来源|作者|供稿)[：: ]\\s*([^\\s|｜]{2,24})").matcher(infoText);
    return m.find() ? m.group(1).trim() : "重庆大学官网";
  }

  /** 包级复用日期解析：优先 {@code primary}，回退 {@code fallback}；非法日期（如 2 月 30 日）安全钳制到 28 日防异常。 */
  static LocalDateTime parseDateTime(String primary, String fallback) {
    String combined = (primary == null ? "" : primary) + " " + (fallback == null ? "" : fallback);
    Matcher m = DATE_PATTERN.matcher(combined);
    if (m.find()) {
      int y = Integer.parseInt(m.group(1));
      int mo = Math.max(1, Math.min(12, Integer.parseInt(m.group(2))));
      int d = Math.max(1, Math.min(28, Integer.parseInt(m.group(3))));
      try {
        return LocalDate.of(y, mo, Integer.parseInt(m.group(3))).atTime(9, 0);
      } catch (Exception ignored) {
        return LocalDate.of(y, mo, d).atTime(9, 0);
      }
    }
    return LocalDateTime.now().withSecond(0).withNano(0);
  }

  static String extractFirstDate(String text) {
    if (text == null) return "";
    Matcher m = DATE_PATTERN.matcher(text);
    return m.find() ? String.format("%s-%02d-%02d", m.group(1), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))) : "";
  }

  /** 剥离 {@code #fragment} 锚点，避免同一篇文章因锚点差异产生重复抓取。 */
  static String normalizeUrl(String url) {
    if (url == null) return "";
    int hash = url.indexOf('#');
    return (hash >= 0 ? url.substring(0, hash) : url).trim();
  }

  /** 按声明优先级逐个匹配选择器，避免 CSS 逗号联合选择器按 DOM 先序误命中宽泛祖先容器。 */
  private static Element firstMatch(Document doc, String... selectors) {
    for (String selector : selectors) {
      Element el = doc.selectFirst(selector);
      if (el != null) return el;
    }
    return null;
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
