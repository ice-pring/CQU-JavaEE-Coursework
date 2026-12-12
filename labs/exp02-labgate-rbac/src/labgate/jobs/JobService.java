package labgate.jobs;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import labgate.auth.*;
import labgate.core.*;
import labgate.db.*;
import labgate.domain.*;
import labgate.events.*;
import labgate.io.FileDigest;
import labgate.service.*;

/** 有界后台执行器；提交、监控与取消都经过服务层授权。 */
public final class JobService implements AutoCloseable {
  private final Database db;
  private final AccessGateway gate;
  private final AuthorizationEngine engine;
  private final Audit audit;
  private final Clock clock;
  private final EventBus events;
  private final Path exports;
  private final JobHooks hooks;
  private final ConcurrentMap<String, CancellationToken> cancellations = new ConcurrentHashMap<>();
  private final ThreadPoolExecutor executor =
      new ThreadPoolExecutor(
          2,
          2,
          0,
          TimeUnit.SECONDS,
          new ArrayBlockingQueue<>(8),
          r -> {
            Thread t = new Thread(r, "labgate-worker");
            t.setDaemon(false);
            return t;
          },
          new ThreadPoolExecutor.AbortPolicy());

  public JobService(
      Database db,
      AccessGateway gate,
      AuthorizationEngine engine,
      Audit audit,
      Clock clock,
      EventBus events,
      Path exports,
      JobHooks hooks) {
    this.db = db;
    this.gate = gate;
    this.engine = engine;
    this.audit = audit;
    this.clock = clock;
    this.events = events;
    this.exports = exports.toAbsolutePath().normalize();
    this.hooks = hooks;
    db.tx(
        c -> {
          for (JobView j : JobRepository.all(c))
            if (!j.terminal()) {
              Sql.update(
                  c,
                  "UPDATE background_job SET status='FAILED',detail='上次进程退出，任务未完成；请重新提交',updated=?"
                      + " WHERE id=?",
                  clock.instant().toString(),
                  j.id());
              audit.append(
                  c,
                  j.ownerId(),
                  "task:recover",
                  j.id(),
                  "FAILED",
                  "进程重启后的未完成任务恢复标记",
                  Ids.next("Q"));
            }
          return null;
        });
  }
  /** 提交时固定身份、直接角色根和策略版本，供工作线程持续复验。 */
  public String submit(Session session, TaskCreator creator, String input) {
    String id = Ids.next("J");
    CancellationToken token = new CancellationToken();
    TaskContext context =
        gate.execute(
            session,
            creator.permission(),
            "submit:" + id,
            c -> Target.catalog("TASK"),
            c -> {
              PolicyState p = PolicyState.load(c);
              // 固定直接角色根，工作线程复验时仍按当前继承关系计算有效角色。
              Set<String> roots =
                  new HashSet<>(p.assignments().getOrDefault(session.userId(), Set.of()));
              if (!session.allRoles()) roots.retainAll(session.activeRoles());
              Session frozen = Session.selected(session.userId(), roots);
              String now = clock.instant().toString();
              // 先提交可追踪的排队记录，再交给线程池，重启恢复也以该记录为依据。
              Sql.update(
                  c,
                  "INSERT INTO"
                      + " background_job(id,owner_id,kind,status,processed,total,detail,result_path,created,updated,policy_revision,role_roots)"
                      + " VALUES(?,?,?,'QUEUED',0,0,'已排队','',?,?,?,?)",
                  id,
                  session.userId(),
                  creator.kind(),
                  now,
                  now,
                  p.version(),
                  String.join(",", new TreeSet<>(roots)));
              return new TaskContext(
                  id,
                  frozen,
                  p.version(),
                  creator.permission(),
                  db,
                  engine,
                  audit,
                  clock,
                  events,
                  exports,
                  token,
                  hooks);
            });
    cancellations.put(id, token);
    try {
      BackgroundTask task = creator.build(context, input);
      executor.execute(
          () -> {
            try {
              task.run();
            } finally {
              cancellations.remove(id);
            }
          });
    } catch (RuntimeException error) {
      cancellations.remove(id);
      AppException described =
          error instanceof RejectedExecutionException
              ? new AppException("TASK_QUEUE_FULL", "后台队列已满，本次任务未开始；请待现有任务结束后再提交。", error)
              : TaskFailures.describe(error);
      // 构造或入队失败时补记终态与审计，使已登记的任务具有明确结果。
      try {
        db.tx(
            c -> {
              Sql.update(
                  c,
                  "UPDATE background_job SET status='FAILED',detail=?,updated=? WHERE" + " id=?",
                  described.getMessage(),
                  clock.instant().toString(),
                  id);
              audit.append(
                  c,
                  session.userId(),
                  "task:submit",
                  id,
                  "FAILED",
                  described.code() + " · " + described.getMessage(),
                  Ids.next("Q"));
              return null;
            });
      } catch (RuntimeException recordError) {
        described.addSuppressed(recordError);
      }
      AppLog.LOGGER.log(Level.WARNING, "Task submission " + id + " " + described.code(), described);
      throw described.withReference(id);
    }
    return id;
  }

  public List<JobView> list(Session s) {
    return gate.execute(
        s,
        "job:read",
        "jobs",
        c -> Target.catalog("JOB"),
        c -> {
          PolicyState p = PolicyState.load(c);
          return JobRepository.all(c).stream()
              .filter(j -> engine.decide(p, s, "job:read", j.target()).allowed())
              .map(j -> redact(j, s))
              .toList();
        });
  }

  public JobView detail(Session s, String id) {
    return gate.execute(
        s,
        "job:read",
        id,
        c -> JobRepository.one(c, id).target(),
        c -> redact(JobRepository.one(c, id), s));
  }

  private JobView redact(JobView j, Session s) {
    return j.ownerId().equals(s.userId())
        ? new JobView(
            j.id(),
            j.ownerId(),
            j.kind(),
            j.status(),
            j.processed(),
            j.total(),
            j.detail(),
            "请使用结果查看入口",
            j.created(),
            j.policyVersion(),
            j.roleRoots())
        : new JobView(
            j.id(),
            j.ownerId(),
            j.kind(),
            j.status(),
            j.processed(),
            j.total(),
            j.detail(),
            "仅任务所有者可取结果",
            j.created(),
            j.policyVersion(),
            j.roleRoots());
  }

  private record ResultBundle(JobView task, ExportReceipt receipt) {}

  private ResultBundle authorizedResult(Session s, String id) {
    return gate.execute(
        s,
        "job:read",
        id,
        c -> JobRepository.one(c, id).target(),
        c -> {
          JobView j = checkedResult(c, s, id);
          return new ResultBundle(
              j, j.kind().equals("EXPORT_LOANS") ? ExportReceipt.load(c, id) : null);
        });
  }

  private JobView checkedResult(Connection c, Session s, String id) throws SQLException {
    JobView j = JobRepository.one(c, id);
    Checks.require(j.ownerId().equals(s.userId()), "RESULT_OWNER", "只能取得本人任务的结果。");
    Checks.require(j.status().equals("SUCCEEDED"), "RESULT_NOT_READY", "任务尚未成功完成。");
    PolicyState p = PolicyState.load(c);
    String permission = j.kind().equals("IMPORT_ASSETS") ? "asset:import" : "report:export";
    Decision d = engine.decide(p, s, permission, Target.catalog("RESULT"));
    Checks.require(d.allowed(), d.code(), d.reason());
    Checks.require(p.version() == j.policyVersion(), "RESULT_POLICY_CHANGED", "授权版本已变化，请重新生成结果。");
    Checks.require(!j.roleRoots().isBlank(), "RESULT_CONTEXT_UNAVAILABLE", "此报告缺少原角色上下文，请重新生成。");
    Session original =
        Session.selected(s.userId(), new HashSet<>(Arrays.asList(j.roleRoots().split(","))));
    Checks.require(
        p.effectiveRoles(s).containsAll(p.effectiveRoles(original)),
        "RESULT_ROLE_CHANGED",
        "当前激活角色少于生成时的角色，请重新激活原角色或生成报告。");
    return j;
  }

  public String result(Session s, String id) {
    ResultBundle bundle = authorizedResult(s, id);
    if (bundle.receipt() == null) return bundle.task().result();
    ReportVerification verification = verify(s, id, bundle);
    Checks.require(verification.matches(), "RESULT_INTEGRITY", "报告内容与生成凭据不一致，请重新生成；可在核验入口查看详情。");
    return verification.task().result();
  }

  public ReportVerification verifyResult(Session s, String id) {
    ResultBundle bundle = authorizedResult(s, id);
    Checks.require(bundle.receipt() != null, "RESULT_NOT_REPORT", "此任务是设备导入，没有可核验的报告文件。");
    return verify(s, id, bundle);
  }

  private ReportVerification verify(Session s, String id, ResultBundle first) {
    Path path;
    try {
      path = Path.of(first.task().result()).toAbsolutePath().normalize();
    } catch (java.nio.file.InvalidPathException error) {
      throw new AppException("RESULT_PATH", "报告路径记录无效，请重新生成。", error).withReference(id);
    }
    Checks.require(
        path.equals(exports.resolve(id + "-loans.csv")), "RESULT_PATH", "报告路径与任务不一致，请联系管理员核验。");
    // 文件 I/O 不占用策略事务锁；读取后再验证身份、版本与角色，拒绝检查期间的撤权。
    FileDigest actual;
    try {
      actual = FileDigest.read(path);
    } catch (AppException error) {
      AppLog.LOGGER.log(Level.WARNING, "Cannot verify report " + id, error);
      throw error.withReference(id);
    }
    hooks.afterResultRead(id);
    return gate.execute(
        s,
        "job:read",
        "verify-result:" + id,
        c -> JobRepository.one(c, id).target(),
        c -> {
          ResultBundle current =
              new ResultBundle(checkedResult(c, s, id), ExportReceipt.load(c, id));
          Checks.require(current.equals(first), "RESULT_CHANGED", "报告凭据发生变化，请重新核验。");
          ReportVerification report =
              new ReportVerification(current.task(), current.receipt(), actual);
          audit.append(
              c,
              s.userId(),
              "report:verify",
              id,
              report.matches() ? "MATCH" : "MISMATCH",
              report.matches() ? "文件与生成凭据一致" : "文件摘要或字节数与生成凭据不一致",
              Ids.next("Q"),
              "生成 SHA-256=" + report.receipt().sha256() + "\n实测 SHA-256=" + actual.sha256());
          return report;
        });
  }

  public void cancel(Session s, String id) {
    gate.execute(
        s,
        "job:cancel",
        id,
        c -> JobRepository.one(c, id).target(),
        c -> {
          JobView j = JobRepository.one(c, id);
          Checks.require(!j.terminal(), "TASK_FINISHED", "任务已结束，不能再取消。");
          Checks.require(cancellations.containsKey(id), "TASK_NOT_RUNNING", "当前进程中没有可取消的执行实例。");
          // 取消意图与成功审计共同提交；回滚不能留下仍然生效的内存标志。
          Sql.update(
              c,
              "UPDATE background_job SET cancel_requested=TRUE,detail='已请求取消，等待安全检查点',updated=?"
                  + " WHERE id=?",
              clock.instant().toString(),
              id);
          return null;
        });
  }

  public int runningCount() {
    return executor.getActiveCount();
  }

  @Override
  public void close() {
    cancellations.values().forEach(CancellationToken::request);
    executor.shutdown();
    boolean interrupted = false;
    try {
      while (true) {
        try {
          if (executor.awaitTermination(1, TimeUnit.SECONDS)) break;
        } catch (InterruptedException e) {
          interrupted = true;
        }
      }
    } finally {
      if (interrupted) Thread.currentThread().interrupt();
    }
    labgate.core.AppLog.LOGGER.info("Background executor closed safely");
  }
}
