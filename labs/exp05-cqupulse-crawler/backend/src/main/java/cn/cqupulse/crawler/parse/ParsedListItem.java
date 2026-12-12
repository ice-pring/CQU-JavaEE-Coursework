package cn.cqupulse.crawler.parse;

/**
 * 列表页解析产出的候选文章 DTO，用于增量查重、详情抓取并作为 {@code hint} 补全详情页缺失的封面、日期与讲座元信息。
 * {@code url} 已剥离 {@code #fragment} 锚点；{@code coverImageUrl} 与 {@code lecture*} 字段可为 {@code null}。
 */
public record ParsedListItem(
    String url,
    String title,
    String dateText,
    String excerpt,
    String coverImageUrl,
    String lectureSpeaker,
    String lectureTimeText,
    String lectureLocation) {}
