package cn.cqupulse.search;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;

/**
 * 基于 Apache Lucene {@link SmartChineseAnalyzer}（HMM 统计模型）的中文分词器。
 * 统一服务于全文检索、校园热词/相关推荐特征抽取与 64 位 SimHash 语义指纹计算，确保词法口径一致。
 */
public final class ChineseTokenizer {
  /** 高校新闻定制停用词表，滤除虚词、校名泛词与公文元信息标签，避免淹没热词榜与相似度计算。 */
  private static final Set<String> STOP_WORDS = Set.of(
      "的", "了", "在", "是", "和", "与", "及", "为", "对", "中", "等", "于", "将", "由", "就",
      "重庆", "大学", "重庆大学", "我校", "学校", "开展", "举行", "召开", "关于", "通知", "公告",
      "活动", "工作", "学院", "同学", "老师", "师生", "进行", "通过", "推进", "进一步", "相关",
      "来源", "作者", "搜索", "阅读", "编辑", "审核", "摄影", "供稿", "点击", "浏览", "发布",
      "时间", "地点", "主讲人", "简介", "报告", "教授", "中心", "新闻", "单位", "日期", "表示",
      "指出", "强调", "现场", "参加", "会议", "期间", "方面", "重要", "加强", "深入", "持续",
      "2025", "2026", "2027", "11", "10", "12", "01", "02", "news", "http", "https", "www", "cqu", "edu");

  /** 线程安全单例（底层通过 ThreadLocal 复用 Tokenizer） */
  private final SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();

  /**
   * 执行 SmartCN 中文分词与基础噪声过滤：仅保留长度 {@code >= 2} 且非纯数字的小写词项（保序不去重），
   * 滤除中文单字与无意义编号以提升倒排检索与 SimHash 信噪比。
   */
  public List<String> tokenize(String text) {
    if (text == null || text.isBlank()) return List.of();
    List<String> tokens = new ArrayList<>();
    // 严格遵循 Lucene TokenStream 生命周期：reset() -> incrementToken() -> end() -> close()
    try (TokenStream stream = analyzer.tokenStream("content", new StringReader(text))) {
      CharTermAttribute term = stream.addAttribute(CharTermAttribute.class);
      stream.reset();
      while (stream.incrementToken()) {
        String word = term.toString().trim().toLowerCase(Locale.ROOT);
        if (word.length() >= 2 && !word.matches("\\d+")) {
          tokens.add(word);
        }
      }
      stream.end();
    } catch (IOException ex) {
      throw new IllegalStateException("中文分词执行失败", ex);
    }
    return tokens;
  }

  /**
   * 面向校园热词云与相关推荐的精炼分词：
   * 在 {@link #tokenize} 基础上过滤停用词、超长异常串（{@code > 12} 字符）与纯 ASCII 词项。
   */
  public List<String> tokenizeForHotTerms(String text) {
    return tokenize(text).stream()
        .filter(w -> w.length() >= 2 && w.length() <= 12)
        .filter(w -> !STOP_WORDS.contains(w))
        .filter(w -> !w.matches("^[0-9a-z._-]+$"))
        .toList();
  }

  /**
   * 合并标题与正文分词并截断前 600 词以空格拼接，生成入库 {@code search_tokens} 字段，
   * 兼顾核心内容覆盖与存储/扫描开销控制。
   */
  public String joinTokens(String title, String body) {
    String combined = (title == null ? "" : title) + " " + (body == null ? "" : body);
    List<String> tokens = tokenize(combined);
    if (tokens.size() > 600) {
      tokens = tokens.subList(0, 600);
    }
    return String.join(" ", tokens);
  }
}
