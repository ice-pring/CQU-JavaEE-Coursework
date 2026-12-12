package campusloop.jobs;

import java.time.LocalDateTime;

// 可变进度以数据库行为准，身份、筛选、范围和文件令牌创建后固定。
public record ExportJob(
    long id,
    JobActor actor,
    ExportRequest request,
    long policyRevision,
    String scopeHash,
    String scopeLabel,
    String token,
    JobStatus status,
    boolean cancelRequested,
    LocalDateTime createdAt,
    LocalDateTime startedAt,
    LocalDateTime finishedAt,
    LocalDateTime sourceTime,
    int rowsDone,
    int totalRows,
    long byteSize,
    String sha256,
    Long publishedRevision,
    String message) {}
