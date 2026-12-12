package cn.cqupulse.domain;

import java.time.LocalDateTime;

/**
 * 经清洗管道净化、元数据抽取与指纹化后入库的校内新闻核心领域实体（映射 {@code news_article} 表）。
 * 汇聚防 XSS 净化正文 {@code cleanHtml}、本地化封面图、学术讲座日程元数据、双重去重指纹（SHA-256 / 64 位 SimHash）
 * 及预分词 {@code searchTokens}；{@code attachmentCount} 与 {@code aliasCount} 为查询时子查询聚合计数。
 */
public record NewsArticle(
    long id,
    String canonicalUrl,
    long sourceId,
    String sourceCode,
    String sourceName,
    String host,
    String channel,
    String title,
    String normalizedTitle,
    String author,
    LocalDateTime publishedAt,
    String summary,
    String cleanHtml,
    String plainText,
    String rawHtmlSample,
    String coverImageUrl,
    int readMinutes,
    String eventTimeText,
    LocalDateTime eventStartAt,
    String eventLocation,
    String eventSpeaker,
    String contentSha256,
    long simhash64,
    String searchTokens,
    int attachmentCount,
    int aliasCount,
    LocalDateTime createdAt,
    LocalDateTime updatedAt) {}
