package cn.cqupulse.crawler.parse;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 站点解析策略工厂与注册表（Factory / Registry Pattern）。
 * 启动期按 {@link SiteParser#parserCode()} 索引 Spring 注入的全部策略（运行期只读线程安全），以 {@link LinkedHashMap} 保持展示顺序稳定。
 */
public final class SiteParserRegistry {
  private final Map<String, SiteParser> registry = new LinkedHashMap<>();

  public SiteParserRegistry(List<SiteParser> parsers) {
    for (SiteParser parser : parsers) {
      registry.put(parser.parserCode(), parser);
    }
  }

  /** 按策略编码路由解析器，未注册时抛出 {@link IllegalArgumentException}（Fail-Fast）。 */
  public SiteParser require(String parserCode) {
    SiteParser parser = registry.get(parserCode);
    if (parser == null) {
      throw new IllegalArgumentException("未注册的站点解析策略: " + parserCode);
    }
    return parser;
  }

  /** 返回按注册顺序排列的全部解析策略视图。 */
  public Collection<SiteParser> all() {
    return registry.values();
  }
}
