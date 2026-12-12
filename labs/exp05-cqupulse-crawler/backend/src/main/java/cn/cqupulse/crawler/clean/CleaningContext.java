package cn.cqupulse.crawler.clean;

import cn.cqupulse.crawler.parse.ParsedArticle;
import cn.cqupulse.domain.ArticleAttachment;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.domain.NewsArticle;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 五步清洗责任链的共享流转上下文（生命周期限定为单篇清洗，非线程共享）。
 * 初始化时截留原始 HTML 样本供审计对照，随各环节填充净化正文、附件、日程与指纹，最终经 {@link #toArticle} 装配为 {@link NewsArticle}。
 */
public final class CleaningContext {
  // 只读输入元数据
  private final CrawlSource source;
  private final ParsedArticle parsed;
  private final boolean allowNetworkImageFetch;

  // 责任链第 1~3 环填充：净化正文、审计样本、封面与附件
  private String workingHtml;
  private String rawHtmlSample;
  private String plainText = "";
  private String summary = "";
  private String coverImageUrl;
  private int readMinutes = 1;
  // 责任链第 4 环填充：讲座/通知结构化日程（供日程视图与 ICS 导出）
  private String eventTimeText;
  private LocalDateTime eventStartAt;
  private String eventLocation;
  private String eventSpeaker;
  // 责任链第 4~5 环填充：跨站去重指纹与预分词串
  private String normalizedTitle = "";
  private String contentSha256 = "";
  private long simhash64 = 0L;
  private String searchTokens = "";
  private final List<ArticleAttachment> attachments = new ArrayList<>();

  /** 构造单篇清洗上下文；{@code allowNetworkImageFetch} 为 {@code false} 时离线跳过网络拉图。 */
  public CleaningContext(CrawlSource source, ParsedArticle parsed, boolean allowNetworkImageFetch) {
    this.source = source;
    this.parsed = parsed;
    this.allowNetworkImageFetch = allowNetworkImageFetch;
    this.workingHtml = parsed.rawContentHtml() == null ? "" : parsed.rawContentHtml();
    // 截断保留原始 HTML 片段用于“净化前后对照”审计展示，防止超长原始页导致单行记录膨胀
    this.rawHtmlSample = this.workingHtml.length() <= 2400
        ? this.workingHtml
        : this.workingHtml.substring(0, 2400) + "\n<!-- ...已截断保留样本 -->";
    this.coverImageUrl = parsed.coverImageUrl();
    this.eventTimeText = parsed.eventTimeText();
    this.eventLocation = parsed.eventLocation();
    this.eventSpeaker = parsed.eventSpeaker();
  }

  public CrawlSource source() { return source; }
  public ParsedArticle parsed() { return parsed; }
  public boolean allowNetworkImageFetch() { return allowNetworkImageFetch; }

  public String workingHtml() { return workingHtml; }
  public void setWorkingHtml(String workingHtml) { this.workingHtml = workingHtml; }
  public String rawHtmlSample() { return rawHtmlSample; }
  public String plainText() { return plainText; }
  public void setPlainText(String plainText) { this.plainText = plainText; }
  public String summary() { return summary; }
  public void setSummary(String summary) { this.summary = summary; }
  public String coverImageUrl() { return coverImageUrl; }
  public void setCoverImageUrl(String coverImageUrl) { this.coverImageUrl = coverImageUrl; }
  public int readMinutes() { return readMinutes; }
  public void setReadMinutes(int readMinutes) { this.readMinutes = readMinutes; }
  public String eventTimeText() { return eventTimeText; }
  public void setEventTimeText(String eventTimeText) { this.eventTimeText = eventTimeText; }
  public LocalDateTime eventStartAt() { return eventStartAt; }
  public void setEventStartAt(LocalDateTime eventStartAt) { this.eventStartAt = eventStartAt; }
  public String eventLocation() { return eventLocation; }
  public void setEventLocation(String eventLocation) { this.eventLocation = eventLocation; }
  public String eventSpeaker() { return eventSpeaker; }
  public void setEventSpeaker(String eventSpeaker) { this.eventSpeaker = eventSpeaker; }
  public String normalizedTitle() { return normalizedTitle; }
  public void setNormalizedTitle(String normalizedTitle) { this.normalizedTitle = normalizedTitle; }
  public String contentSha256() { return contentSha256; }
  public void setContentSha256(String contentSha256) { this.contentSha256 = contentSha256; }
  public long simhash64() { return simhash64; }
  public void setSimhash64(long simhash64) { this.simhash64 = simhash64; }
  public String searchTokens() { return searchTokens; }
  public void setSearchTokens(String searchTokens) { this.searchTokens = searchTokens; }
  public List<ArticleAttachment> attachments() { return attachments; }

  /** 装配为待落库的 {@link NewsArticle}（缺失发布时间回退 {@code now}，初始主键与合并计数置 0）。 */
  public NewsArticle toArticle(LocalDateTime now) {
    return new NewsArticle(
        0L,
        parsed.url(),
        source.id(),
        source.code(),
        source.siteName() + " · " + source.name(),
        source.host(),
        source.category(),
        parsed.title(),
        normalizedTitle,
        parsed.author(),
        parsed.publishedAt() != null ? parsed.publishedAt() : now,
        summary,
        workingHtml,
        plainText,
        rawHtmlSample,
        coverImageUrl,
        readMinutes,
        eventTimeText,
        eventStartAt,
        eventLocation,
        eventSpeaker,
        contentSha256,
        simhash64,
        searchTokens,
        attachments.size(),
        0,
        now,
        now);
  }
}
