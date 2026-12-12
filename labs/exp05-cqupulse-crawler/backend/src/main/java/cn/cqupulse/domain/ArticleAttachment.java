package cn.cqupulse.domain;

/**
 * 从新闻正文提取并归一化的附件领域实体（映射 {@code article_attachment} 表）。
 * {@code fileExt} 为不含点号的小写扩展名（如 {@code pdf}、{@code docx}）。
 */
public record ArticleAttachment(
    long id,
    long articleId,
    String fileName,
    String fileUrl,
    String fileExt) {}
