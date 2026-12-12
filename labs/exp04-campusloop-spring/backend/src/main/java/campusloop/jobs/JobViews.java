package campusloop.jobs;

import campusloop.application.BusinessException;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.PolicyState;
import campusloop.persistence.Database;
import campusloop.persistence.MemberRepository;
import campusloop.persistence.Sql;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

// 任务元数据按拥有者读取，下载能力另以当前读取范围计算。
public final class JobViews {
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");
  private final Database database;
  private final JobService jobs;

  public JobViews(Database database, JobService jobs) {
    this.database = database;
    this.jobs = jobs;
  }

  public Map<String, Object> overview(AccessSubject subject, int page, Long id) {
    MemberRepository.page(page);
    return database.snapshot(
        c -> {
          JobStore.manage(c, subject);
          var policy = PolicyState.actor(c, subject.userId());
          Map<String, Object> view = new LinkedHashMap<>();
          List<Map<String, String>> kinds = new ArrayList<>();
          for (ReportKind kind : ReportKind.values())
            try {
              JobScope.current(policy, subject, kind);
              kinds.add(Map.of("code", kind.name(), "label", kind.getLabel()));
            } catch (BusinessException denied) {
              // 当前角色仅呈现实际可创建的报表。
            }
          view.put("kinds", kinds);
          view.put("running", jobs.isRunning());
          long total;
          try (var statement =
                  Sql.prepare(
                      c, "SELECT COUNT(*) FROM background_job WHERE actor_id=?", subject.userId());
              var rows = statement.executeQuery()) {
            rows.next();
            total = rows.getLong(1);
          }
          int pages = (int) Math.max(1, (total + 9) / 10), current = Math.min(page, pages);
          List<Map<String, Object>> records = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT id FROM background_job WHERE actor_id=? ORDER BY created_at DESC,id"
                          + " DESC LIMIT 10 OFFSET ?",
                      subject.userId(),
                      (current - 1) * 10);
              var rows = statement.executeQuery()) {
            while (rows.next())
              records.add(card(policy, subject, JobStore.load(c, rows.getLong(1), false)));
          }
          view.put("items", records);
          view.put("total", total);
          view.put("page", current);
          view.put("pages", pages);
          if (id != null)
            view.put("selected", card(policy, subject, JobStore.owned(c, id, subject, false)));
          try (var statement =
                  Sql.prepare(c, "SELECT COUNT(*) FROM job_slot WHERE job_id IS NOT NULL");
              var rows = statement.executeQuery()) {
            rows.next();
            view.put("occupied", rows.getInt(1));
          }
          return view;
        });
  }

  // 按当前权限和任务状态计算可用操作，把失败原因和进展统一投影给管理页。
  private Map<String, Object> card(PolicyState policy, AccessSubject subject, ExportJob job) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", job.id());
    row.put("kind", job.request().kind().name());
    row.put("label", job.request().kind().getLabel());
    row.put("status", job.status().name());
    row.put(
        "statusLabel",
        job.cancelRequested() && !job.status().isTerminal() ? "正在取消" : job.status().getLabel());
    row.put("terminal", job.status().isTerminal());
    row.put("created", time(job.createdAt()));
    row.put("started", time(job.startedAt()));
    row.put("finished", time(job.finishedAt()));
    row.put("sourceTime", time(job.sourceTime()));
    row.put("rows", job.rowsDone());
    row.put("totalRows", job.totalRows());
    row.put("bytes", job.byteSize());
    row.put("sha256", job.sha256());
    row.put("scope", job.scopeLabel());
    row.put("revision", job.policyRevision());
    row.put(
        "publishedRevisionLabel",
        job.publishedRevision() == null ? "待发布" : "v" + job.publishedRevision());
    row.put("roles", String.join("、", job.actor().roots().stream().sorted().toList()));
    row.put("keyword", job.request().keyword());
    row.put("side", job.request().side());
    row.put("state", job.request().state());
    row.put("result", job.request().result());
    row.put("message", job.message());
    row.put("cancellable", job.status().cancellable() && !job.cancelRequested());
    row.put(
        "percent",
        job.status() == JobStatus.SUCCEEDED
            ? 100
            : job.totalRows() > 0
                ? Math.min(99, (int) ((long) job.rowsDone() * 100 / job.totalRows()))
                : 0);
    boolean downloadable = false;
    String reason = "";
    if (job.status() == JobStatus.SUCCEEDED)
      try {
        jobs.downloadScope(policy, subject, job);
        downloadable = true;
      } catch (BusinessException denied) {
        reason = denied.getMessage();
      }
    row.put("downloadable", downloadable);
    row.put("downloadReason", reason);
    return row;
  }

  private static String time(LocalDateTime value) {
    return value == null ? "—" : value.format(TIME);
  }
}
