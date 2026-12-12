package cn.cqupulse.crawler.clean;

import cn.cqupulse.domain.ArticleAttachment;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/**
 * 清洗责任链第 2 环：URL 规范化、安全外链加固与附件提取器（GoF 责任链模式 — ConcreteHandler）。
 * 将正文链接与图片转为绝对 {@code http/https} 地址、追加 {@code rel="noopener noreferrer"} 防反向 Tabnabbing，
 * 剔除占位像素图，并按首次出现顺序去重提取文档及 VSB 动态下载接口附件。
 */
public final class UrlNormalizeProcessor implements ArticleProcessor {
  /** 允许自动识别提取的办公文档与归档附件扩展名白名单 */
  private static final Set<String> ATTACHMENT_EXTS = Set.of("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "zip", "rar");

  @Override
  public String name() {
    return "UrlNormalizeProcessor";
  }

  @Override
  public void process(CleaningContext context) {
    String baseUrl = context.parsed().url();
    Document doc = Jsoup.parseBodyFragment(context.workingHtml(), baseUrl);
    // 按首次出现顺序对正文中多处引用的同一附件去重
    Set<String> seenUrls = new LinkedHashSet<>();

    for (Element a : doc.select("a[href]")) {
      String abs = a.absUrl("href").trim();
      // 二次防御：剔除任何非 http/https 链接（含 mailto/ftp），仅保留纯文本
      if (abs.isEmpty() || !(abs.startsWith("http://") || abs.startsWith("https://"))) {
        a.removeAttr("href");
        continue;
      }
      a.attr("href", abs);
      a.attr("target", "_blank");
      // 阻断反向 Tabnabbing（window.opener）并避免泄露本站 Referer
      a.attr("rel", "noopener noreferrer");

      String ext = detectAttachmentExt(abs, a.text());
      if (ext != null && seenUrls.add(abs)) {
        String fileName = a.text().replaceAll("\\s+", " ").trim();
        if (fileName.isEmpty() || fileName.length() < 2) {
          fileName = "附件." + ext;
        }
        context.attachments().add(new ArticleAttachment(0L, 0L, fileName, abs, ext.toUpperCase(Locale.ROOT)));
      }
    }

    // 清除老旧站群空白占位像素图并将有效图片转为绝对 URL，供第 3 环本地缓存使用
    for (Element img : doc.select("img[src]")) {
      String abs = img.absUrl("src").trim();
      if (abs.isEmpty() || abs.contains("blank.png") || abs.contains("spacer")) {
        img.remove();
      } else {
        img.attr("src", abs);
      }
    }

    context.setWorkingHtml(doc.body().html().trim());
  }

  /**
   * 识别文档附件扩展名（优先匹配路径后缀，兼容 VSB 无静态后缀的 {@code download.jsp}/{@code downloadattach} 接口并回退 {@code "FILE"}）；非附件返回 {@code null}。
   */
  private static String detectAttachmentExt(String url, String anchorText) {
    String lowerUrl = url.toLowerCase(Locale.ROOT);
    int q = lowerUrl.indexOf('?');
    String pathOnly = q >= 0 ? lowerUrl.substring(0, q) : lowerUrl;
    for (String ext : ATTACHMENT_EXTS) {
      if (pathOnly.endsWith("." + ext)) return ext;
    }
    if (lowerUrl.contains("download.jsp") || lowerUrl.contains("downloadattach")
        || (anchorText != null && (anchorText.contains("附件") || anchorText.contains("下载表") || anchorText.contains(".pdf") || anchorText.contains(".doc")))) {
      String lowerText = anchorText == null ? "" : anchorText.toLowerCase(Locale.ROOT);
      for (String ext : ATTACHMENT_EXTS) {
        if (lowerText.contains("." + ext)) return ext;
      }
      return "FILE";
    }
    return null;
  }
}
