package cn.cqupulse.domain;

import java.time.LocalDateTime;

/**
 * 跨站重复报道合并后的多源溯源实体（映射 {@code article_source_alias} 表）。
 * 当不同校内站点转载同一报道并经精确指纹或 SimHash 合并至主文章时，记录副源站信息与命中依据 {@code matchReason}。
 */
public record ArticleSourceAlias(
    long id,
    long articleId,
    long sourceId,
    String sourceName,
    String host,
    String originUrl,
    String originTitle,
    String matchReason,
    LocalDateTime detectedAt) {}
