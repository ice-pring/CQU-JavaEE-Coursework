package cn.cqupulse.crawler.parse;

import java.time.LocalDateTime;

/**
 * 详情页解析产出的原始结构化文章 DTO（五步清洗责任链的输入契约）。
 * 注意：{@code rawContentHtml} 未经 XSS 净化，严禁直接入库或前端渲染，必须先经 {@code CleaningPipeline} 处理；
 * {@code coverImageUrl} 与日程字段（{@code event*}）允许为 {@code null}。
 */
public record ParsedArticle(
    String url,
    String title,
    String author,
    LocalDateTime publishedAt,
    String rawContentHtml,
    String coverImageUrl,
    String summaryHint,
    String eventTimeText,
    String eventLocation,
    String eventSpeaker) {}
