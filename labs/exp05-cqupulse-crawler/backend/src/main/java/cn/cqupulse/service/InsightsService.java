package cn.cqupulse.service;

import cn.cqupulse.crawler.clean.FingerprintProcessor;
import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.search.ChineseTokenizer;
import cn.cqupulse.search.NewsSearchService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 新闻智能推荐与校园脉动多维洞察服务。
 * 融合热词 Jaccard、64 位 SimHash 汉明距离与同频道权重生成可解释相关推荐，
 * 并聚合发文趋势、官网/新闻网双站对比、学院部处活跃榜、五校区分布及近期学术预告。
 */
public final class InsightsService {
  /** 重庆大学学院/研究院/职能部处实体匹配正则 */
  private static final Pattern CQU_UNIT_PATTERN = Pattern.compile(
      "([\\u4e00-\\u9fa5]{2,14}(?:学院|书院|研究院|学部|本科生院|研究生院|宣传部|学工部|研工部|招就处|团委|科研院|社科处|国际处|发规处|科发院|校友总会|校医院|图书馆|档案馆))");

  /** 相关推荐条目（百分制综合分 + 最多 4 个共享关键词） */
  public record RelatedItem(long id, String title, String channel, String sourceName,
      String publishedAt, double score, List<String> sharedKeywords) {}

  private final ArticleRepository articleRepository;
  private final NewsSearchService searchService;
  private final ChineseTokenizer tokenizer;

  public InsightsService(ArticleRepository articleRepository, NewsSearchService searchService,
      ChineseTokenizer tokenizer) {
    this.articleRepository = articleRepository;
    this.searchService = searchService;
    this.tokenizer = tokenizer;
  }

  /**
   * 多特征混合相关推荐：{@code score = (jaccard * 0.7 + simBonus + channelBonus) * 100}。
   * 综合高价值词项交并比、64 位 SimHash 语义距离（{@code < 24} 线性加分）与同频道偏好（{@code +0.14}），
   * 滤除总分 {@code <= 1.0} 的弱相关候选后按得分降序返回。
   */
  public List<RelatedItem> relatedArticles(NewsArticle target, int limit) {
    Set<String> baseTokens = new HashSet<>(tokenizer.tokenizeForHotTerms(target.searchTokens()));
    // 候选池限定最近 200 篇，兼顾时效性与详情页毫秒级响应
    List<NewsArticle> pool = articleRepository.findRecentForAnalysis(200);
    List<RelatedItem> scored = new ArrayList<>();

    for (NewsArticle cand : pool) {
      if (cand.id() == target.id()) continue;
      Set<String> candTokens = new HashSet<>(tokenizer.tokenizeForHotTerms(cand.searchTokens()));
      List<String> shared = new ArrayList<>();
      for (String t : baseTokens) {
        if (candTokens.contains(t)) shared.add(t);
      }
      int union = baseTokens.size() + candTokens.size() - shared.size();
      double jaccard = union <= 0 ? 0.0 : (double) shared.size() / union;

      double simBonus = 0.0;
      if (target.simhash64() != 0L && cand.simhash64() != 0L) {
        int dist = FingerprintProcessor.hammingDistance(target.simhash64(), cand.simhash64());
        // 64 位 SimHash 汉明距离 < 24 时按线性公式给予语义加分
        simBonus = Math.max(0.0, (24 - dist) / 60.0);
      }
      double channelBonus = target.channel().equals(cand.channel()) ? 0.14 : 0.0;
      double totalScore = Math.round((jaccard * 0.7 + simBonus + channelBonus) * 1000.0) / 10.0;

      if (totalScore > 1.0) {
        scored.add(new RelatedItem(
            cand.id(),
            cand.title(),
            cand.channel(),
            cand.sourceName(),
            cand.publishedAt() == null ? "" : cand.publishedAt().toString().substring(0, 10),
            totalScore,
            shared.stream().limit(4).toList()));
      }
    }

    return scored.stream()
        .sorted(Comparator.comparingDouble(RelatedItem::score).reversed())
        .limit(Math.max(1, limit))
        .toList();
  }

  /**
   * 聚合校园脉动洞察大屏数据：单次遍历最近 300 篇文章归集日期趋势、双站指标、学院活跃榜与五校区分布，
   * 并叠加全库汇总统计、跨站合并案例、校园热词及近期学术预告。
   */
  public Map<String, Object> buildAnalytics() {
    List<NewsArticle> recent = articleRepository.findRecentForAnalysis(300);

    // 每日发文趋势（TreeMap 按日期自然升序）与官网/新闻网双站篇幅、配图统计
    TreeMap<LocalDate, Integer> dailyMap = new TreeMap<>();
    Map<String, Integer> siteCount = new LinkedHashMap<>();
    Map<String, Long> siteWords = new LinkedHashMap<>();
    Map<String, Integer> siteImages = new LinkedHashMap<>();

    // 学院部处实体频次与重庆大学五校区双维计数
    Map<String, Integer> unitCounts = new LinkedHashMap<>();
    Map<String, int[]> campusCounts = new LinkedHashMap<>();
    for (String c : List.of("A校区", "B校区", "C校区", "虎溪校区", "科学城校区")) {
      campusCounts.put(c, new int[] {0, 0}); // [总提及文章数, 其中含讲座/日程数]
    }

    for (NewsArticle a : recent) {
      if (a.publishedAt() != null) {
        dailyMap.merge(a.publishedAt().toLocalDate(), 1, Integer::sum);
      }
      String siteLabel = "www.cqu.edu.cn".equals(a.host()) ? "重庆大学官网" : "重庆大学新闻网";
      siteCount.merge(siteLabel, 1, Integer::sum);
      siteWords.merge(siteLabel, (long) (a.plainText() == null ? 0 : a.plainText().length()), Long::sum);
      int imgs = a.cleanHtml() == null ? 0 : countOccurrences(a.cleanHtml(), "<img");
      siteImages.merge(siteLabel, imgs, Integer::sum);

      String unit = extractCquUnit(a.author(), a.title());
      if (unit != null) {
        unitCounts.merge(unit, 1, Integer::sum);
      }

      boolean isEvent = a.eventTimeText() != null || "学术预告".equals(a.channel());
      for (String campus : extractCampuses(a)) {
        int[] stat = campusCounts.get(campus);
        if (stat != null) {
          stat[0]++;
          if (isEvent) stat[1]++;
        }
      }
    }

    // 学院/部处活跃榜取 Top 10（频次降序，同分按名称稳定排序）
    List<Map<String, Object>> collegeRanking = unitCounts.entrySet().stream()
        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
        .limit(10)
        .map(e -> Map.<String, Object>of("name", e.getKey(), "count", e.getValue()))
        .toList();

    // 仅返回有报道覆盖的校区，避免图表出现零值空柱
    List<Map<String, Object>> campusDistribution = campusCounts.entrySet().stream()
        .filter(e -> e.getValue()[0] > 0)
        .map(e -> Map.<String, Object>of(
            "campus", e.getKey(),
            "articles", e.getValue()[0],
            "events", e.getValue()[1]))
        .toList();

    // 仅保留最近 18 个有发文的活跃日期构造趋势曲线
    List<Map<String, Object>> dailySeries = dailyMap.entrySet().stream()
        .skip(Math.max(0, dailyMap.size() - 18))
        .map(e -> Map.<String, Object>of("date", e.getKey().toString(), "count", e.getValue()))
        .toList();

    List<Map<String, Object>> siteComparison = new ArrayList<>();
    for (var entry : siteCount.entrySet()) {
      String label = entry.getKey();
      int cnt = entry.getValue();
      long avgWords = cnt == 0 ? 0 : Math.round((double) siteWords.getOrDefault(label, 0L) / cnt);
      siteComparison.add(Map.of(
          "site", label,
          "articles", cnt,
          "avgWords", avgWords,
          "inlineImages", siteImages.getOrDefault(label, 0)));
    }

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("totalArticles", articleRepository.totalArticles());
    out.put("totalMergedDuplicates", articleRepository.totalMergedAliases());
    out.put("totalAttachments", articleRepository.totalAttachments());
    out.put("channelCounts", articleRepository.countByChannel());
    out.put("dailySeries", dailySeries);
    out.put("siteComparison", siteComparison);
    out.put("collegeRanking", collegeRanking);
    out.put("campusDistribution", campusDistribution);
    out.put("hotTerms", searchService.topHotTerms(18));
    out.put("mergedCases", articleRepository.findMergedShowcase(15));
    out.put("upcomingEvents", articleRepository.findUpcomingEvents(12).stream().map(a -> {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", a.id());
      m.put("title", a.title());
      m.put("channel", a.channel());
      m.put("sourceName", a.sourceName());
      m.put("eventSpeaker", a.eventSpeaker());
      m.put("eventTimeText", a.eventTimeText());
      m.put("eventLocation", a.eventLocation());
      m.put("publishedAt", a.publishedAt());
      return m;
    }).toList());
    return out;
  }

  /**
   * 优先从供稿单位（次选标题）正则抽取重庆大学学院/部处实体名，
   * 剥离“重庆大学”“党委”等冗余前缀并过滤泛称；未识别返回 {@code null}。
   */
  static String extractCquUnit(String author, String title) {
    String[] candidates = {author, title};
    for (String text : candidates) {
      if (text == null || text.isBlank()) continue;
      Matcher m = CQU_UNIT_PATTERN.matcher(text);
      if (m.find()) {
        String unit = m.group(1)
            .replaceFirst("^(?:重庆大学|中共重庆大学|来自|供稿|党委)", "")
            .trim();
        // 排除长度过短的碎片及非具体机构泛称
        if (unit.length() >= 3 && !unit.equals("各学院") && !unit.equals("二级学院")) {
          return unit;
        }
      }
    }
    return null;
  }

  /**
   * 基于标题、活动地点与正文中的校区名称及校内地标别名，识别文章关联的重庆大学五校区去重集合
   * （跨校区联合活动可能同时命中多个校区）。
   */
  static Set<String> extractCampuses(NewsArticle a) {
    String combined = (a.title() == null ? "" : a.title()) + " "
        + (a.eventLocation() == null ? "" : a.eventLocation()) + " "
        + (a.plainText() == null ? "" : a.plainText());
    Set<String> found = new HashSet<>();
    // A 校区兼容主教学楼、民主湖等核心地标别名
    if (combined.contains("A校区") || combined.contains("A区") || combined.contains("主教学楼") || combined.contains("民主湖")) {
      found.add("A校区");
    }
    if (combined.contains("B校区") || combined.contains("B区")) {
      found.add("B校区");
    }
    if (combined.contains("C校区") || combined.contains("C区")) {
      found.add("C校区");
    }
    if (combined.contains("虎溪校区") || combined.contains("虎溪")) {
      found.add("虎溪校区");
    }
    // 科学城校区兼容“西部科学城”及历史/关联提法“两江校区”
    if (combined.contains("科学城校区") || combined.contains("西部科学城") || combined.contains("两江校区")) {
      found.add("科学城校区");
    }
    return found;
  }

  /** 统计子串非重叠出现次数（用于计算净化正文内联 {@code <img} 数量）。 */
  private static int countOccurrences(String text, String sub) {
    int count = 0;
    int idx = 0;
    while ((idx = text.indexOf(sub, idx)) >= 0) {
      count++;
      idx += sub.length();
    }
    return count;
  }
}
