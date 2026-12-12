package campusloop.jobs;

import campusloop.application.BusinessException;
import campusloop.application.Passwords;
import campusloop.authorization.*;
import campusloop.persistence.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

// 持久化有界队列、固定身份与文件发布边界集中在任务应用服务中。
public final class JobService implements AutoCloseable {
  public static final int MAX_ROWS = 20_000;
  public static final int CAPACITY = 10;

  // 下载租约持有已校验的字节快照，HTTP传输结束后归还并发下载配额。
  public static final class Download implements AutoCloseable {
    private final long id;
    private final ReportKind kind;
    private final byte[] content;
    private final String sha256;
    private final Semaphore permits;
    private final AtomicBoolean closed = new AtomicBoolean();

    private Download(long id, ReportKind kind, byte[] content, String sha256, Semaphore permits) {
      this.id = id;
      this.kind = kind;
      this.content = content;
      this.sha256 = sha256;
      this.permits = permits;
    }

    public long id() {
      return id;
    }

    public ReportKind kind() {
      return kind;
    }

    public byte[] content() {
      return content;
    }

    public String sha256() {
      return sha256;
    }

    @Override
    public void close() {
      if (closed.compareAndSet(false, true)) permits.release();
    }
  }

  private final Database database;
  private final Clock clock;
  private final ExportFiles files;
  private final ReportWriterProvider writer;
  private final Map<ReportKind, TaskCreator> creators;
  private final Set<Long> active = ConcurrentHashMap.newKeySet();
  private final AtomicBoolean accepting = new AtomicBoolean(true);
  private final AtomicBoolean started = new AtomicBoolean();
  private final Semaphore downloads = new Semaphore(4, true);
  private final ScheduledExecutorService executor =
      Executors.newScheduledThreadPool(
          2,
          task -> {
            Thread thread = new Thread(task, "campusloop-export");
            thread.setDaemon(true);
            return thread;
          });

  public JobService(Database database, Clock clock, Path directory) throws IOException {
    this(
        database,
        clock,
        new ExportFiles(directory),
        ReportWriterProvider.csv(),
        List.of(new TradeTaskCreator(), new AuditTaskCreator()));
  }

  public JobService(
      Database database,
      Clock clock,
      ExportFiles files,
      ReportWriterProvider writer,
      List<TaskCreator> creators) {
    this.database = database;
    this.clock = clock;
    this.files = files;
    this.writer = writer;
    Map<ReportKind, TaskCreator> configured = new EnumMap<>(ReportKind.class);
    for (var creator : creators)
      if (configured.putIfAbsent(creator.kind(), creator) != null)
        throw new IllegalArgumentException("报表创建器重复");
    this.creators = Map.copyOf(configured);
  }

  public Clock clock() {
    return clock;
  }

  public ExportFiles files() {
    return files;
  }

  public ReportWriterProvider writer() {
    return writer;
  }

  public boolean isRunning() {
    return started.get() && !executor.isShutdown();
  }

  public void start() {
    if (started.compareAndSet(false, true)) {
      recover();
      for (int worker = 0; worker < 2; worker++)
        executor.scheduleWithFixedDelay(this::pumpSafely, 0, 500, TimeUnit.MILLISECONDS);
    }
  }

  private void pumpSafely() {
    try {
      processOne();
    } catch (RuntimeException error) {
      System.getLogger(getClass().getName())
          .log(System.Logger.Level.WARNING, "导出任务将在下一轮继续核验", error);
    }
  }

  // 固定创建时的身份、范围与筛选，和任务槽占用一起提交，避免受理超出容量的任务。
  public long create(AccessSubject subject, ExportRequest request, String key) {
    if (!accepting.get()) throw new BusinessException(503, "应用正在结束后台工作，请稍后再创建导出。");
    if (!key.matches("[a-zA-Z0-9-]{20,80}")) throw new BusinessException(400, "提交凭据已更新，请刷新后重新创建。");
    if (!creators.containsKey(request.kind())) throw new BusinessException(400, "当前报表类型暂不可用。");
    return database.transaction(
        c -> {
          // 同一账户串行受理幂等键；独立账户和其他交易继续使用各自的资源锁。
          try (var statement =
                  Sql.prepare(
                      c, "SELECT id FROM app_user WHERE id=? FOR UPDATE", subject.userId());
              var rows = statement.executeQuery()) {
            if (!rows.next()) throw new BusinessException(403, "当前账号无法创建导出。");
          }
          JobScope scope = JobScope.current(c, subject, request.kind());
          JobActor actor = JobActor.capture(scope.policy(), subject);
          String hash =
              Passwords.digest(
                  request.fingerprint()
                      + "\n"
                      + scope.hash()
                      + "\n"
                      + String.join("\n", actor.roots().stream().sorted().toList()));
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT id,request_hash FROM background_job WHERE actor_id=? AND"
                          + " request_key=?",
                      subject.userId(),
                      key);
              var rows = statement.executeQuery()) {
            if (rows.next()) {
              if (!hash.equals(rows.getString(2)))
                throw new BusinessException(409, "同一凭据对应的筛选或角色已变化，请刷新后重新创建。");
              return rows.getLong(1);
            }
          }
          long id =
              Sql.insert(
                  c,
                  "INSERT INTO"
                      + " background_job(actor_id,kind,side_filter,state_filter,result_filter,keyword,request_key,request_hash,request_id,policy_revision,scope_hash,scope_label,file_token,status,created_at)"
                      + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'QUEUED',?)",
                  subject.userId(),
                  request.kind().name(),
                  request.side(),
                  request.state(),
                  request.result(),
                  request.keyword(),
                  key,
                  hash,
                  actor.requestId(),
                  scope.revision(),
                  scope.hash(),
                  scope.label(),
                  UUID.randomUUID().toString(),
                  LocalDateTime.now(clock));
          boolean reserved = false;
          for (int slot = 1; slot <= CAPACITY; slot++)
            if (Sql.update(
                    c, "UPDATE job_slot SET job_id=? WHERE slot_no=? AND job_id IS NULL", id, slot)
                == 1) {
              reserved = true;
              break;
            }
          if (!reserved) throw new BusinessException(503, "当前10个导出任务槽已满，请在已有任务完成后重试。");
          for (String root : actor.roots().stream().sorted().toList())
            Sql.update(c, "INSERT INTO job_actor_role VALUES(?,?)", id, root);
          AuditStore.write(
              c,
              subject,
              "report:create",
              target(id, subject.userId()),
              "SUCCESS",
              scope.revision(),
              "已受理" + request.kind().getLabel() + "导出 #" + id,
              "读取范围：" + scope.label() + "；筛选摘要=" + request.fingerprint(),
              clock);
          return id;
        });
  }

  public ExportJob get(AccessSubject subject, long id) {
    return database.snapshot(c -> JobStore.owned(c, id, subject, false));
  }

  // 排队任务立即释放槽位；运行任务记录取消意图，由工作线程在检查点结束。
  public void cancel(AccessSubject subject, long id) {
    database.transaction(
        c -> {
          var job = JobStore.owned(c, id, subject, true);
          if (!job.status().cancellable()) throw new BusinessException(409, "任务已结束，请查看当前结果。");
          if (job.status() == JobStatus.QUEUED) {
            Sql.update(
                c,
                "UPDATE background_job SET"
                    + " status='CANCELLED',cancel_requested=TRUE,finished_at=?,message='已取消排队任务'"
                    + " WHERE id=?",
                LocalDateTime.now(clock),
                id);
            JobStore.release(c, id);
          } else Sql.update(c, "UPDATE background_job SET cancel_requested=TRUE WHERE id=?", id);
          AuditStore.write(
              c,
              subject,
              "report:cancel",
              target(id, subject.userId()),
              "SUCCESS",
              PolicyState.actor(c, subject.userId()).revision(),
              "导出任务 #" + id + "已受理取消",
              "工作线程在安全检查点结束，已发布结果继续保留。",
              clock);
          return null;
        });
  }

  // 每个工作线程只取一份任务；数据库任务槽限制排队与运行任务总量。
  public boolean processOne() {
    recover();
    if (!accepting.get()) return false;
    List<Long> queued =
        database.read(
            c -> {
              List<Long> ids = new ArrayList<>();
              try (var statement =
                      Sql.prepare(
                          c,
                          "SELECT id FROM background_job WHERE status='QUEUED' ORDER BY"
                              + " created_at,id LIMIT 10");
                  var rows = statement.executeQuery()) {
                while (rows.next()) ids.add(rows.getLong(1));
              }
              return ids;
            });
    for (long id : queued) {
      if (!active.add(id)) continue;
      ExportJob original = null;
      try {
        original = database.snapshot(c -> JobStore.load(c, id, false));
        ExportJob claimed =
            database.transaction(
                c -> {
                  var current = JobStore.load(c, id, true);
                  if (current.status() != JobStatus.QUEUED) return null;
                  verify(c, current);
                  Sql.update(
                      c,
                      "UPDATE background_job SET status='RUNNING',started_at=? WHERE id=?",
                      LocalDateTime.now(clock),
                      id);
                  return JobStore.load(c, id, false);
                });
        if (claimed == null) continue;
        // 调度只依赖创建器协议；具体工厂决定报表任务类型，执行顺序由任务模板固定。
        creators.get(claimed.request().kind()).create(this, claimed).run();
        return true;
      } catch (JobStopped stopped) {
        if (original != null) stop(original, stopped.status(), stopped.getMessage());
      } catch (TransactionFailure failure) {
        if (original != null && failure.outcome() == TransactionFailure.Outcome.UNKNOWN)
          uncertain(original);
        else throw failure;
      } finally {
        active.remove(id);
      }
    }
    return false;
  }

  public ExportDataset snapshot(ExportJob job, Database.Work<ExportDataset> selection) {
    return database.snapshot(
        c -> {
          var current = JobStore.load(c, job.id(), false);
          requireStage(current, job, JobStatus.RUNNING);
          verify(c, current);
          return selection.run(c);
        });
  }

  // 记录快照对应的来源时间和总行数，供进度页展示并用于后续校验。
  public void rowsReady(ExportJob job, int total, LocalDateTime sourceTime) {
    if (total > MAX_ROWS) throw new BusinessException(422, "本次记录超过20000行，请缩小筛选范围。");
    database.transaction(
        c -> {
          var current = JobStore.load(c, job.id(), true);
          requireStage(current, job, JobStatus.RUNNING);
          verify(c, current);
          Sql.update(
              c,
              "UPDATE background_job SET total_rows=?,source_time=? WHERE id=?",
              total,
              sourceTime,
              job.id());
          return null;
        });
  }

  public void progress(ExportJob job, int rows) {
    database.transaction(
        c -> {
          var current = JobStore.load(c, job.id(), true);
          requireStage(current, job, JobStatus.RUNNING);
          verify(c, current);
          Sql.update(c, "UPDATE background_job SET rows_done=? WHERE id=?", rows, job.id());
          return null;
        });
  }

  // 先持久化行数、字节数和摘要凭据，再移动文件，使中断或未知提交结果可重新核验。
  // 发布前先保存临时文件的大小和摘要等证明，便于中断后检查实际产物。
  public void prepare(ExportJob job, PreparedExport proof) {
    database.transaction(
        c -> {
          var current = JobStore.load(c, job.id(), true);
          requireStage(current, job, JobStatus.RUNNING);
          verify(c, current);
          if (current.totalRows() != proof.rows()) throw new IllegalStateException("生成行数与读取快照不一致");
          Sql.update(
              c,
              "UPDATE background_job SET status='PUBLISHING',rows_done=?,byte_size=?,sha256=? WHERE"
                  + " id=?",
              proof.rows(),
              proof.bytes(),
              proof.sha256(),
              job.id());
          return null;
        });
  }

  // 文件完整性、当前授权范围和任务阶段均复核通过后，发布成功并释放任务槽。
  public void publish(ExportJob original) {
    database.transaction(
        c -> {
          var current = JobStore.load(c, original.id(), true);
          if (current.status() == JobStatus.SUCCEEDED) return null;
          requireStage(current, original, JobStatus.PUBLISHING, JobStatus.VERIFYING);
          var scope = verify(c, current);
          try {
            files.verified(current.token(), current.byteSize(), current.sha256());
          } catch (IOException failure) {
            throw new UncheckedIOException(failure);
          }
          Sql.update(
              c,
              "UPDATE background_job SET"
                  + " status='SUCCEEDED',finished_at=?,published_revision=?,message='' WHERE id=?",
              LocalDateTime.now(clock),
              scope.revision(),
              current.id());
          JobStore.release(c, current.id());
          AuditStore.write(
              c,
              current.actor().subject(),
              "report:publish",
              target(current.id(), current.actor().userId()),
              "SUCCESS",
              scope.revision(),
              "导出任务 #" + current.id() + "已发布",
              "行数="
                  + current.rowsDone()
                  + "；字节="
                  + current.byteSize()
                  + "；SHA-256="
                  + current.sha256()
                  + "；源快照="
                  + current.sourceTime(),
              clock);
          return null;
        });
  }

  // 任务运行期间持续核验取消意图及当前范围，权限撤回后结束旧范围的生成工作。
  private JobScope verify(Connection c, ExportJob job) throws SQLException {
    if (job.cancelRequested()) throw new JobStopped(JobStatus.CANCELLED, "任务已按请求取消。");
    if (!accepting.get() || Thread.currentThread().isInterrupted())
      throw new JobStopped(JobStatus.INTERRUPTED, "应用结束时中断了生成，可重新创建任务。");
    JobScope current;
    try {
      current = JobScope.current(c, job.actor().subject(), job.request().kind());
    } catch (AccessDenied revoked) {
      throw new JobStopped(JobStatus.STALE, "任务使用的角色或读取权限已变化，请按当前角色重新导出。");
    }
    // 即使仍有导出权限，也要确认可读取的行范围与创建任务时一致。
    if (!current.hash().equals(job.scopeHash()))
      throw new JobStopped(JobStatus.STALE, "任务读取范围已变化，请按当前范围重新导出。");
    return current;
  }

  // 分阶段回写时确认任务仍是本次尝试，防止过期工作线程覆盖新进展。
  private static void requireStage(ExportJob current, ExportJob original, JobStatus... stages) {
    if (!current.token().equals(original.token()))
      throw new JobStopped(JobStatus.INTERRUPTED, "任务生成标识已变化。");
    if (!List.of(stages).contains(current.status()))
      throw new JobStopped(
          current.status().isTerminal() ? current.status() : JobStatus.INTERRUPTED,
          "任务已结束或执行阶段已变化。");
  }

  // 文件已经移动而提交结果未知时，依据准备凭据和当前状态收敛结果。
  public void uncertain(ExportJob job) {
    try {
      reconcile(job.id());
    } catch (RuntimeException failure) {
      try {
        database.transaction(
            c -> {
              Sql.update(
                  c,
                  "UPDATE background_job SET status='VERIFYING',message='提交结果待核验' WHERE id=? AND"
                      + " status IN ('RUNNING','PUBLISHING')",
                  job.id());
              return null;
            });
      } catch (RuntimeException recordFailure) {
        failure.addSuppressed(recordFailure);
      }
      System.getLogger(getClass().getName())
          .log(System.Logger.Level.WARNING, "导出任务 #" + job.id() + "等待恢复核验", failure);
    }
  }

  // 恢复只处理未结束且当前未被工作线程持有的任务，依据准备凭据核对文件和数据库状态。
  public void recover() {
    List<Long> ids =
        database.read(
            c -> {
              List<Long> result = new ArrayList<>();
              try (var statement =
                      Sql.prepare(
                          c,
                          "SELECT id FROM background_job WHERE status IN"
                              + " ('RUNNING','PUBLISHING','VERIFYING') ORDER BY id LIMIT 10");
                  var rows = statement.executeQuery()) {
                while (rows.next()) result.add(rows.getLong(1));
              }
              return result;
            });
    for (long id : ids)
      if (active.add(id)) {
        try {
          reconcile(id);
        } finally {
          active.remove(id);
        }
      }
  }

  private void reconcile(long id) {
    ExportJob job = database.transaction(c -> JobStore.load(c, id, true));
    // 恢复只处理已开始生成的任务，排队任务仍由工作线程正常认领。
    if (job.status().isTerminal() || job.status() == JobStatus.QUEUED) return;
    if (job.sha256().isEmpty()) {
      stop(job, JobStatus.INTERRUPTED, "上次生成在文件准备完成前结束，请重新创建任务。");
      return;
    }
    try {
      database.snapshot(c -> verify(c, job));
      if (!files.existsComplete(job.token())) {
        files.verifyPart(job.token(), job.byteSize(), job.sha256());
        files.publish(job.token());
      }
      publish(job);
    } catch (JobStopped stopped) {
      stop(job, stopped.status(), stopped.getMessage());
    } catch (UncheckedIOException failure) {
      IOException reason = failure.getCause();
      stop(
          job,
          reason instanceof ArtifactInvalid ? JobStatus.CORRUPT : JobStatus.FAILED,
          reason.getMessage());
    } catch (IOException failure) {
      stop(
          job,
          failure instanceof ArtifactInvalid ? JobStatus.CORRUPT : JobStatus.FAILED,
          failure.getMessage());
    }
  }

  public void stop(ExportJob original, JobStatus status, String message) {
    String note = message.length() > 500 ? message.substring(0, 500) : message;
    JobStatus actual =
        database.transaction(
            c -> {
              var current = JobStore.load(c, original.id(), true);
              if (current.status().isTerminal()) return current.status();
              Sql.update(
                  c,
                  "UPDATE background_job SET status=?,finished_at=?,message=? WHERE id=?",
                  status.name(),
                  LocalDateTime.now(clock),
                  note,
                  current.id());
              JobStore.release(c, current.id());
              AuditStore.system(
                  c,
                  "report:stop",
                  target(current.id(), current.actor().userId()),
                  "导出任务 #" + current.id() + "：" + status.getLabel(),
                  note,
                  clock);
              return status;
            });
    if (actual != JobStatus.SUCCEEDED && actual != JobStatus.CORRUPT)
      try {
        files.discard(original.token());
      } catch (IOException failure) {
        System.getLogger(getClass().getName())
            .log(System.Logger.Level.WARNING, "导出临时文件待清理 #" + original.id(), failure);
      }
  }

  // 读取完整校验后的文件快照，再复核下载身份和范围；租约覆盖后续HTTP传输。
  public Download download(AccessSubject subject, long id) {
    if (!downloads.tryAcquire()) throw new BusinessException(503, "同时下载较多，请稍后重试。");
    boolean handed = false;
    try {
      ExportJob job =
          database.snapshot(
              c -> {
                var own = JobStore.owned(c, id, subject, false);
                downloadScope(c, subject, own);
                return own;
              });
      byte[] content;
      try {
        content = files.verified(job.token(), job.byteSize(), job.sha256());
      } catch (ArtifactInvalid invalid) {
        markCorrupt(job, invalid.getMessage());
        throw new BusinessException(409, invalid.getMessage());
      } catch (IOException unavailable) {
        throw new BusinessException(503, "暂时无法读取导出文件，请稍后重试。");
      }
      database.transaction(
          c -> {
            var current = JobStore.owned(c, id, subject, false);
            var scope = downloadScope(c, subject, current);
            AuditStore.write(
                c,
                subject,
                "report:download",
                target(id, subject.userId()),
                "SUCCESS",
                scope.revision(),
                "已受理导出任务 #" + id + "的下载",
                "字节=" + content.length + "；SHA-256=" + current.sha256(),
                clock);
            return null;
          });
      Download download = new Download(id, job.request().kind(), content, job.sha256(), downloads);
      handed = true;
      return download;
    } finally {
      if (!handed) downloads.release();
    }
  }

  public JobScope downloadScope(Connection c, AccessSubject subject, ExportJob job)
      throws SQLException {
    return downloadScope(PolicyState.actor(c, subject.userId()), subject, job);
  }

  public JobScope downloadScope(PolicyState policy, AccessSubject subject, ExportJob job) {
    if (job.status() != JobStatus.SUCCEEDED) throw new BusinessException(409, "任务结果尚不可下载，请查看当前状态。");
    var fixed = JobScope.current(policy, job.actor().subject(), job.request().kind());
    var current = JobScope.current(policy, subject, job.request().kind());
    if (!fixed.hash().equals(job.scopeHash()) || !current.hash().equals(job.scopeHash()))
      throw new BusinessException(403, "当前读取范围与这份文件的生成范围已变化，请重新导出。");
    return current;
  }

  private void markCorrupt(ExportJob job, String reason) {
    database.transaction(
        c -> {
          var current = JobStore.load(c, job.id(), true);
          if (current.status() == JobStatus.SUCCEEDED) {
            Sql.update(
                c,
                "UPDATE background_job SET status='CORRUPT',message=? WHERE id=?",
                reason,
                job.id());
            AuditStore.system(
                c,
                "report:verify",
                target(job.id(), job.actor().userId()),
                "导出任务 #" + job.id() + "文件核验未通过",
                reason,
                clock);
          }
          return null;
        });
  }

  private static AccessTarget target(long id, long owner) {
    return new AccessTarget("SYSTEM", id, owner, 0, "", 0, false);
  }

  @Override
  public void close() {
    accepting.set(false);
    executor.shutdown();
    try {
      if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
        executor.shutdownNow();
        if (!executor.awaitTermination(5, TimeUnit.SECONDS))
          System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "导出工作线程结束超时");
      }
    } catch (InterruptedException interrupted) {
      executor.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }
}
