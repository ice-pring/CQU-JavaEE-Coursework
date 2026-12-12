package cn.cqupulse.search;

import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.ArticleRepository.PageResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 新闻全文检索、KWIC 高亮摘要与校园热词统计服务。
 * 结合 H2 参数化多条件过滤分页与 Apache Lucene BM25 多域相关性打分，
 * 生成防 XSS 的 {@code <mark>} 高亮片段并在 {@code sort=relevance} 模式下按 BM25 重排当前页命中。
 */
public final class NewsSearchService {
  /** 校园热词条目（{@code count} 为出现文章篇数 DF） */
  public record HotTerm(String term, int count) {}

  /** 单条检索命中项（附安全高亮标题、KWIC 摘要及可选 BM25 得分） */
  public record SearchHit(NewsArticle article, String highlightedTitle, String highlightedSummary,
      Double relevanceScore) {}

  /** 分页检索响应视图 */
  public record SearchPage(List<SearchHit> items, List<String> terms, long total, int page, int size, long totalPages) {}

  /** 命令面板/实时联想精简文章项 */
  public record SuggestArticle(long id, String title, String highlightedTitle, String channel,
      String sourceName, String publishedAt) {}

  /** 实时联想聚合结果（热词建议 + 匹配文章快览） */
  public record SuggestResult(String query, List<HotTerm> terms, List<SuggestArticle> articles) {}

  private final ArticleRepository articleRepository;
  private final ChineseTokenizer tokenizer;
  /** 可选 Lucene 索引（为 null 时降级为纯 H2 检索，便于单测） */
  private final LuceneSearchIndex luceneIndex;

  public NewsSearchService(ArticleRepository articleRepository, ChineseTokenizer tokenizer) {
    this(articleRepository, tokenizer, null);
  }

  public NewsSearchService(ArticleRepository articleRepository, ChineseTokenizer tokenizer,
      LuceneSearchIndex luceneIndex) {
    this.articleRepository = articleRepository;
    this.tokenizer = tokenizer;
    this.luceneIndex = luceneIndex;
  }

  /**
   * 执行多条件新闻检索、Lucene BM25 相关性评分与防 XSS 高亮渲染；
   * 在 {@code sort=relevance} 模式下按 BM25 得分对当前页结果二次重排。
   */
  public SearchPage search(ArticleSearchQuery query) {
    List<String> terms = extractQueryTerms(query.keyword());
    // 仅在有检索词且 Lucene 可用时计算前 300 篇候选文档的 BM25 得分
    Map<Long, Double> bm25Scores = (luceneIndex != null && !terms.isEmpty())
        ? luceneIndex.searchBm25(query.keyword(), 300)
        : Map.of();

    PageResult page = articleRepository.query(
        query.channel(), query.host(), terms,
        query.onlyAttachments(), query.onlyEvents(), query.onlyBookmarked(),
        query.clientId(), query.sort(), query.page(), query.size());
    List<SearchHit> hits = new ArrayList<>(page.items().stream()
        .map(article -> new SearchHit(
            article,
            highlight(article.title(), terms),
            highlight(buildSnippet(article, terms), terms),
            bm25Scores.get(article.id())))
        .toList());
    // 相关度排序模式下按 BM25 得分降序重排当前页，同分回退按发布时间倒序
    if ("relevance".equalsIgnoreCase(query.sort()) && !bm25Scores.isEmpty()) {
      hits.sort(Comparator
          .comparingDouble((SearchHit h) -> h.relevanceScore() == null ? 0.0 : h.relevanceScore())
          .reversed()
          .thenComparing((SearchHit h) -> h.article().publishedAt(), Comparator.reverseOrder()));
    }
    return new SearchPage(hits, terms, page.total(), page.page(), page.size(), page.totalPages());
  }

  /**
   * 实时检索联想与全局命令面板（Cmd/Ctrl+K）建议：
   * {@code limit} 钳制在 {@code [1, 10]}，空输入时返回默认热门词与最新快讯。
   */
  public SuggestResult suggest(String rawQuery, int limit) {
    String q = rawQuery == null ? "" : rawQuery.trim();
    int safeLimit = Math.min(10, Math.max(1, limit));
    List<HotTerm> allHot = topHotTerms(24);
    List<HotTerm> matchedTerms;
    if (q.isEmpty()) {
      matchedTerms = allHot.stream().limit(6).toList();
    } else {
      String lower = q.toLowerCase(Locale.ROOT);
      matchedTerms = allHot.stream()
          .filter(t -> t.term().toLowerCase(Locale.ROOT).contains(lower))
          .limit(6)
          .toList();
    }
    SearchPage page = search(ArticleSearchQuery.builder().keyword(q).page(1).size(safeLimit).build());
    List<SuggestArticle> articles = page.items().stream().map(hit -> {
      NewsArticle a = hit.article();
      String rawDt = a.publishedAt() == null ? "" : a.publishedAt().toString();
      String dt = rawDt.length() >= 10 ? rawDt.substring(0, 10) : rawDt;
      return new SuggestArticle(a.id(), a.title(), hit.highlightedTitle(), a.channel(), a.sourceName(), dt);
    }).toList();
    return new SuggestResult(q, matchedTerms, articles);
  }

  /**
   * 采样最近 160 篇文章的预分词文本，按文档频次（DF，单篇去重）统计校园热词榜，
   * 防止单篇长篇通稿重复高频词扭曲全校热点排行。
   */
  public List<HotTerm> topHotTerms(int topN) {
    Map<String, Integer> freq = new HashMap<>();
    for (String tokenDoc : articleRepository.recentSearchTokens(160)) {
      if (tokenDoc == null || tokenDoc.isBlank()) continue;
      // 单篇去重统计 DF，比原始词频 TF 更能反映全校关注广度
      Set<String> perArticle = new LinkedHashSet<>(tokenizer.tokenizeForHotTerms(tokenDoc));
      for (String word : perArticle) {
        freq.merge(word, 1, Integer::sum);
      }
    }
    return freq.entrySet().stream()
        .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
            .thenComparing(Map.Entry.comparingByKey()))
        .limit(Math.max(1, topN))
        .map(e -> new HotTerm(e.getKey(), e.getValue()))
        .toList();
  }

  /**
   * 按空白切分短语并交由 SmartCN 分词；若单字或短编号被分词器滤空，回退保留原词防止精确短词检索失效。
   */
  private List<String> extractQueryTerms(String keyword) {
    if (keyword == null || keyword.isBlank()) return List.of();
    Set<String> terms = new LinkedHashSet<>();
    for (String part : keyword.trim().split("\\s+")) {
      if (part.isBlank()) continue;
      List<String> segs = tokenizer.tokenize(part);
      if (segs.isEmpty()) {
        // 兜底保留单字/短编号原词，避免被 SmartCN 长度或纯数字规则丢弃
        terms.add(part.toLowerCase(Locale.ROOT));
      } else {
        terms.addAll(segs);
      }
    }
    return new ArrayList<>(terms);
  }

  /**
   * 构造以最早命中词为中心的上下文摘要窗口（前溯 32 字符、最长 150 字符，两端按需补省略号）；
   * 无关键词或正文未直接命中时回退默认摘要。
   */
  private static String buildSnippet(NewsArticle article, List<String> terms) {
    if (terms.isEmpty() || article.plainText() == null || article.plainText().isBlank()) {
      return article.summary();
    }
    String text = article.plainText();
    String lower = text.toLowerCase(Locale.ROOT);
    int hitPos = -1;
    for (String term : terms) {
      int idx = lower.indexOf(term.toLowerCase(Locale.ROOT));
      if (idx >= 0 && (hitPos < 0 || idx < hitPos)) hitPos = idx;
    }
    if (hitPos < 0) return article.summary();
    int start = Math.max(0, hitPos - 32);
    int end = Math.min(text.length(), start + 150);
    String prefix = start > 0 ? "…" : "";
    String suffix = end < text.length() ? "…" : "";
    return prefix + text.substring(start, end) + suffix;
  }

  /**
   * 注入防 XSS 与防正则注入的 {@code <mark>} 高亮标签：
   * 先对原文与词项执行 HTML 转义，再结合 {@link Pattern#quote} 与 {@link Matcher#quoteReplacement} 替换。
   */
  public static String highlight(String rawText, List<String> terms) {
    String escaped = escapeHtml(rawText == null ? "" : rawText);
    if (terms == null || terms.isEmpty()) return escaped;
    StringBuilder pattern = new StringBuilder();
    for (String term : terms) {
      if (term.isBlank()) continue;
      if (pattern.length() > 0) pattern.append('|');
      pattern.append(Pattern.quote(escapeHtml(term)));
    }
    if (pattern.length() == 0) return escaped;
    Matcher m = Pattern.compile(pattern.toString(), Pattern.CASE_INSENSITIVE).matcher(escaped);
    return m.replaceAll(mr -> "<mark>" + Matcher.quoteReplacement(mr.group()) + "</mark>");
  }

  private static String escapeHtml(String s) {
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;");
  }
}
