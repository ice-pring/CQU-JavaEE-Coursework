package cn.cqupulse.crawler.clean;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;

/**
 * 清洗责任链第 1 环：存储型 XSS 防护净化器（GoF 责任链模式 — ConcreteHandler）。
 * 安全不变量：必须排在责任链最前端，先经 Jsoup {@link Safelist} 剥离脚本、危险事件属性与 {@code javascript:}/{@code data:} 伪协议，
 * 并基于 {@code baseUrl} 将相对路径解析为绝对链接，确保后续环节与前端 {@code v-html} 仅处理安全 DOM。
 */
public final class XssSanitizeProcessor implements ArticleProcessor {
  /** 基于 relaxed 白名单收紧：剔除脚本/嵌入/表单标签并关闭相对链接保留，由 Jsoup 在净化期解析绝对路径 */
  private static final Safelist ARTICLE_SAFELIST = Safelist.relaxed()
      .removeTags("iframe", "object", "embed", "form", "input", "button", "script", "style")
      .addAttributes("img", "src", "alt", "title")
      .addAttributes("a", "href", "title")
      .addProtocols("a", "href", "http", "https")
      .addProtocols("img", "src", "http", "https")
      .preserveRelativeLinks(false);

  @Override
  public String name() {
    return "XssSanitizeProcessor";
  }

  @Override
  public void process(CleaningContext context) {
    context.setWorkingHtml(sanitize(context.workingHtml(), context.parsed().url()));
  }

  /**
   * 对原始 HTML 执行白名单净化并清理空段落（{@code baseUrl} 为空时回退主站根路径，供测试与演练接口复用）。
   */
  public static String sanitize(String dirtyHtml, String baseUrl) {
    if (dirtyHtml == null || dirtyHtml.isBlank()) return "";
    // 关闭 prettyPrint 避免引入多余换行空白
    Document.OutputSettings settings = new Document.OutputSettings().prettyPrint(false);
    String base = baseUrl == null ? "https://www.cqu.edu.cn/" : baseUrl;
    String cleaned = Jsoup.clean(dirtyHtml, base, ARTICLE_SAFELIST, settings);
    // 清理 CMS（Word 粘贴常见）残留的仅含 \u00a0 且无图文链接的空段落
    Document doc = Jsoup.parseBodyFragment(cleaned, base);
    doc.select("p").forEach(p -> {
      if (p.text().replace("\u00a0", "").trim().isEmpty() && p.select("img, a").isEmpty()) {
        p.remove();
      }
    });
    return doc.body().html().trim();
  }
}
