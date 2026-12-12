package cn.cqupulse.domain;

import java.time.LocalDateTime;

/**
 * 校内数据源配置与增量同步游标实体（映射 {@code crawl_source} 表）。
 * 存储解析策略键 {@code parserCode}、礼貌限流间隔与合规演示标记，并持久化 {@code lastEtag}/{@code lastModified} 支撑跨重启 HTTP 304 协商。
 */
public record CrawlSource(
    long id,
    String code,
    String name,
    String siteName,
    String host,
    String listUrl,
    String parserCode,
    String category,
    boolean enabled,
    boolean complianceDemo,
    long minIntervalMs,
    int maxItems,
    String lastEtag,
    String lastModified,
    LocalDateTime lastCrawledAt,
    String lastStatus,
    double lastHealthScore) {}
