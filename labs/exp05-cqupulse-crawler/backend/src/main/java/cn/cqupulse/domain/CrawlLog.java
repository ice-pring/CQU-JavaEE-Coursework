package cn.cqupulse.domain;

import java.time.LocalDateTime;

/**
 * 采集运行与安全合规细粒度审计日志实体（映射 {@code crawl_log} 表）。
 * 由 {@code AuditLogListener} 订阅事件总线落库；系统级事件（定时开关、安全诊断等）的 {@code jobId} 允许为 {@code null}。
 */
public record CrawlLog(
    long id,
    Long jobId,
    String sourceCode,
    String level,
    String stage,
    String targetUrl,
    String message,
    LocalDateTime createdAt) {}
