package cn.cqupulse.crawler.parse;

import java.util.List;

/**
 * 校内站点 HTML 解析策略接口（GoF 策略模式 — Strategy），配合 {@link SiteParserRegistry} 屏蔽异构 CMS 的 DOM 差异。
 * 新增校内站点仅需扩展本接口即可接入（开闭原则）；本层仅抽取原始正文片段，XSS 净化统一由下游清洗责任链完成。
 */
public interface SiteParser {
  /** 返回与 {@code crawl_source.parser_code} 对应的唯一策略标识码。 */
  String parserCode();

  /** 返回面向管理端配置界面展示的策略中文描述。 */
  String description();

  /** 解析栏目列表页，返回按页面顺序去重且不超过 {@code maxItems} 的候选条目。 */
  List<ParsedListItem> parseList(String listUrl, String html, int maxItems);

  /** 解析详情页并产出清洗链输入 {@link ParsedArticle}（{@code hint} 可为 {@code null}，用于补全缺失元数据）。 */
  ParsedArticle parseDetail(String detailUrl, String html, ParsedListItem hint);
}
