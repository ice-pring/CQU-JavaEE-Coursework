package cn.cqupulse.domain;

import java.time.LocalDateTime;

/**
 * 单次采集任务执行记录与统计汇总实体（映射 {@code crawl_job} 表）。
 * 记录触发方式（手动/定时/离线回放）、终态、HTTP 304 省流、跨站合并数及健康分（0~100）；运行中 {@code finishedAt} 为 {@code null}。
 */
public record CrawlJob(
    long id,
    Long sourceId,
    String sourceCode,
    String sourceName,
    String triggerType,
    String status,
    LocalDateTime startedAt,
    LocalDateTime finishedAt,
    long durationMs,
    int fetchedPages,
    int skipped304,
    int newArticles,
    int updatedArticles,
    int mergedDuplicates,
    int skippedExisting,
    int failedItems,
    double healthScore,
    String summary) {}
