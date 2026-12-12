package labgate.tests;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import labgate.*;
import labgate.auth.*;
import labgate.core.*;
import labgate.db.*;
import labgate.domain.*;
import labgate.events.*;
import labgate.io.*;
import labgate.jobs.*;
import labgate.security.Passwords;
import labgate.service.*;

/** 通过真实 H2 文件数据库验证权限、事务与并发，不使用模拟仓储代替持久化。 */
public final class TestRunner {
  private static int passed, failed, assertions;
  private static final Session ADMIN = Session.all("U001"),
      LIN = Session.all("U002"),
      ZHOU = Session.all("U003"),
      CHEN = Session.all("U004"),
      AUDIT = Session.all("U005"),
      XIA = Session.all("U006");

  private TestRunner() {}

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-10-27T00:00:00Z");

    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    public Clock withZone(ZoneId zone) {
      return this;
    }

    public Instant instant() {
      return now;
    }

    void advance(long seconds) {
      now = now.plusSeconds(seconds);
    }
  }

  private static final class Pause implements JobHooks {
    final CountDownLatch reached = new CountDownLatch(1), release = new CountDownLatch(1);
    final boolean publish;

    Pause(boolean publish) {
      this.publish = publish;
    }

    private void block() {
      reached.countDown();
      try {
        if (!release.await(15, TimeUnit.SECONDS)) throw new AppException("TEST_TIMEOUT", "测试同步超时。");
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AppException("TEST_INTERRUPTED", "测试线程被中断。", e);
      }
    }

    public void beforePrepare(String id) {
      if (!publish) block();
    }

    public void beforePublish(String id) {
      if (publish) block();
    }

    void ready() throws Exception {
      ok(reached.await(5, TimeUnit.SECONDS), "worker did not reach checkpoint");
    }
  }

  private static final class Env implements AutoCloseable {
    final Path root;
    final MutableClock clock = new MutableClock();
    final App app;
    final Pause pause;

    Env() throws IOException {
      this(null);
    }

    Env(JobHooks hooks) throws IOException {
      this.pause = hooks instanceof Pause p ? p : null;
      root = Path.of("build", "test-data", UUID.randomUUID().toString()).toAbsolutePath();
      Files.createDirectories(root);
      app =
          new App(
              root.resolve("database/labgate"),
              root.resolve("exports"),
              true,
              clock,
              hooks == null ? JobHooks.NONE : hooks);
    }

    long count(String table) {
      return app.database.tx(c -> Sql.number(c, "SELECT COUNT(*) FROM " + table));
    }

    List<Grant> grants(String role) {
      return app.security.policy(ADMIN).grants().stream()
          .filter(g -> g.roleId().equals(role))
          .toList();
    }

    PermissionPreview remove(String role, String permission) {
      return app.security.preview(
          ADMIN,
          role,
          grants(role).stream().filter(g -> !g.permission().equals(permission)).toList());
    }

    void add(String role, String permission, Scope scope, String asset) {
      List<Grant> all = new ArrayList<>(grants(role));
      all.add(new Grant(role, permission, scope, asset));
      app.security.apply(ADMIN, app.security.preview(ADMIN, role, all).id());
    }

    Path csv(String name, String contents) throws IOException {
      Path p = root.resolve(name);
      Files.writeString(p, contents, StandardCharsets.UTF_8);
      return p;
    }

    JobView waitJob(String id) throws Exception {
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
      while (System.nanoTime() < deadline) {
        JobView j = app.jobs.detail(LIN, id);
        if (j.terminal()) return j;
        Thread.sleep(10);
      }
      throw new AssertionError("Task timeout " + id);
    }

    JobView waitAs(Session s, String id) throws Exception {
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
      while (System.nanoTime() < deadline) {
        JobView j = app.jobs.detail(s, id);
        if (j.terminal()) return j;
        Thread.sleep(10);
      }
      throw new AssertionError("Task timeout " + id);
    }

    public void close() {
      if (pause != null) pause.release.countDown();
      app.close();
    }
  }

  @FunctionalInterface
  private interface Case {
    void run() throws Exception;
  }

  private static void test(String name, Case body) {
    try {
      body.run();
      passed++;
      System.out.println("PASS " + name);
    } catch (Throwable e) {
      failed++;
      System.err.println("FAIL " + name + " : " + e);
      e.printStackTrace();
    }
  }

  private static void ok(boolean condition, String message) {
    assertions++;
    if (!condition) throw new AssertionError(message);
  }

  private static void eq(Object actual, Object expected) {
    ok(Objects.equals(actual, expected), "expected=" + expected + ", actual=" + actual);
  }

  private static void error(String code, Case body) throws Exception {
    try {
      body.run();
      throw new AssertionError("Expected " + code);
    } catch (AppException e) {
      eq(e.code(), code);
    }
  }

  public static void main(String[] args) throws Exception {
    labgate.core.AppLog.LOGGER.setUseParentHandlers(false);
    test(
        "JDBC file and initial graph",
        () -> {
          try (Env e = new Env()) {
            eq(e.count("app_user"), 6L);
            eq(e.count("asset"), 12L);
            ok(Files.exists(e.root.resolve("database/labgate.mv.db")), "missing real database");
          }
        });
    test(
        "Salted credentials and constant-time verifier",
        () -> {
          String a = Passwords.hash("Test1234".toCharArray()),
              b = Passwords.hash("Test1234".toCharArray());
          ok(!a.equals(b), "salt reused");
          ok(Passwords.verify("Test1234".toCharArray(), a), "password mismatch");
          ok(!Passwords.verify("Test1235".toCharArray(), a), "wrong password accepted");
        });
    test(
        "Login and SQL injection resistance",
        () -> {
          try (Env e = new Env()) {
            eq(e.app.security.login("lin", "Demo123!".toCharArray()).userId(), "U002");
            error(
                "LOGIN_FAILED",
                () -> e.app.security.login("' OR '1'='1", "Demo123!".toCharArray()));
            eq(e.count("app_user"), 6L);
          }
        });
    test(
        "Passwords absent from stored credential text",
        () -> {
          try (Env e = new Env()) {
            String stored =
                e.app.database.tx(
                    c -> Sql.string(c, "SELECT password_hash FROM app_user WHERE id='U002'"));
            ok(!stored.contains("Demo123!"), "plaintext password stored");
          }
        });
    test(
        "OWN list and detail agree",
        () -> {
          try (Env e = new Env()) {
            eq(e.app.lab.loans(LIN).size(), 2);
            ok(
                e.app.lab.loans(LIN).stream().allMatch(l -> l.ownerId().equals("U002")),
                "foreign record listed");
            error("OUT_OF_SCOPE", () -> e.app.lab.detail(LIN, "B002"));
          }
        });
    test(
        "LAB list and cross-lab denial",
        () -> {
          try (Env e = new Env()) {
            ok(
                e.app.lab.loans(ZHOU).stream().allMatch(l -> l.labId().equals("L001")),
                "scope mismatch");
            error("OUT_OF_SCOPE", () -> e.app.lab.approve(CHEN, "B001"));
          }
        });
    test(
        "Hidden menu bypass still denied by service",
        () -> {
          try (Env e = new Env()) {
            ok(!e.app.security.capabilities(LIN).contains("iam:manage"), "admin menu visible");
            error("MISSING_PERMISSION", () -> e.app.security.createRole(LIN, "越权角色"));
            eq(
                e.app.database.tx(
                    c ->
                        Sql.number(
                            c,
                            "SELECT COUNT(*) FROM audit_entry WHERE action_code='iam:manage' AND"
                                + " outcome='DENIED'")),
                1L);
          }
        });
    test(
        "No active roles means deny",
        () -> {
          try (Env e = new Env()) {
            error("NO_ACTIVE_ROLE", () -> e.app.lab.assets(Session.selected("U002", Set.of())));
            error("ROLE_NOT_ASSIGNED", () -> e.app.security.activate(LIN, Set.of("R003")));
          }
        });
    test(
        "Removed role cannot stay active in stale session",
        () -> {
          try (Env e = new Env()) {
            Session stale = Session.selected("U002", Set.of("R001"));
            e.app.security.assign(ADMIN, "U002", "R001", false);
            error("NO_ACTIVE_ROLE", () -> e.app.lab.assets(stale));
          }
        });
    test(
        "Permission-specific scopes do not contaminate other actions",
        () -> {
          try (Env e = new Env()) {
            e.add("R001", "asset:manage", Scope.ALL, "");
            error("OUT_OF_SCOPE", () -> e.app.lab.detail(LIN, "B002"));
          }
        });
    test(
        "Specific asset grant remains specific",
        () -> {
          try (Env e = new Env()) {
            String role = e.app.security.createRole(ADMIN, "单设备观察员");
            e.add(role, "asset:read", Scope.ASSET, "E001");
            e.app.security.assign(ADMIN, "U002", role, true);
            e.app.security.assign(ADMIN, "U002", "R001", false);
            eq(e.app.lab.assets(LIN).stream().map(Asset::id).toList(), List.of("E001"));
            ok(
                !e.app.security.can(LIN, "asset:read", Target.asset("E002", "L001")),
                "sibling asset leaked");
          }
        });
    test(
        "Cycle is rolled back",
        () -> {
          try (Env e = new Env()) {
            long v = e.app.security.policy(ADMIN).version();
            error("ROLE_CYCLE", () -> e.app.security.inheritance(ADMIN, "R001", "R002", true));
            eq(e.app.security.policy(ADMIN).version(), v);
          }
        });
    test(
        "Direct role conflict",
        () -> {
          try (Env e = new Env()) {
            error("ROLE_CONFLICT", () -> e.app.security.assign(ADMIN, "U001", "R004", true));
            ok(
                !e.app.security.policy(ADMIN).assignments().get("U001").contains("R004"),
                "conflicting assignment persisted");
          }
        });
    test(
        "Inherited role conflict",
        () -> {
          try (Env e = new Env()) {
            String r = e.app.security.createRole(ADMIN, "审计扩展");
            e.app.security.inheritance(ADMIN, r, "R004", true);
            error("ROLE_CONFLICT", () -> e.app.security.assign(ADMIN, "U001", r, true));
          }
        });
    test(
        "Last administrator assignment protected",
        () -> {
          try (Env e = new Env()) {
            error("LAST_ADMIN", () -> e.app.security.assign(ADMIN, "U001", "R003", false));
          }
        });
    test(
        "Last administrator role and account protected",
        () -> {
          try (Env e = new Env()) {
            error("LAST_ADMIN", () -> e.app.security.roleEnabled(ADMIN, "R003", false));
            error("LAST_ADMIN", () -> e.app.security.userEnabled(ADMIN, "U001", false));
          }
        });
    test(
        "Last administrator grant protected in preview",
        () -> {
          try (Env e = new Env()) {
            error("LAST_ADMIN", () -> e.app.security.preview(ADMIN, "R003", List.of()));
          }
        });
    test(
        "Preview has no policy side effect",
        () -> {
          try (Env e = new Env()) {
            long revision = e.app.security.policy(ADMIN).version(), count = e.count("role_grant");
            PermissionPreview p = e.remove("R001", "asset:read");
            ok(p.changedDecisions() > 0, "impact missing");
            eq(e.count("role_grant"), count);
            eq(e.app.security.policy(ADMIN).version(), revision);
            ok(
                e.app.security.can(LIN, "asset:read", Target.asset("E001", "L001")),
                "preview took effect");
          }
        });
    test(
        "Apply preview changes only intended role",
        () -> {
          try (Env e = new Env()) {
            PermissionPreview p = e.remove("R001", "asset:read");
            e.app.security.apply(ADMIN, p.id());
            error("MISSING_PERMISSION", () -> e.app.lab.assets(LIN));
            eq(e.app.security.policy(ADMIN).version(), p.revision() + 1);
            error("PREVIEW_NOT_FOUND", () -> e.app.security.apply(ADMIN, p.id()));
          }
        });
    test(
        "Stale preview rejected",
        () -> {
          try (Env e = new Env()) {
            PermissionPreview p = e.remove("R001", "asset:read");
            e.app.security.createRole(ADMIN, "改变版本");
            error("STALE_PREVIEW", () -> e.app.security.apply(ADMIN, p.id()));
          }
        });
    test(
        "Preview expiry is enforced",
        () -> {
          try (Env e = new Env()) {
            PermissionPreview p = e.remove("R001", "asset:read");
            e.clock.advance(301);
            error("PREVIEW_EXPIRED", () -> e.app.security.apply(ADMIN, p.id()));
          }
        });
    test(
        "Preview belongs to its creator",
        () -> {
          try (Env e = new Env()) {
            String user =
                e.app.security.createUser(
                    ADMIN, "delegate", "另一管理员", "L001", "Test1234".toCharArray());
            e.app.security.assign(ADMIN, user, "R003", true);
            PermissionPreview p = e.remove("R001", "asset:read");
            error("PREVIEW_NOT_FOUND", () -> e.app.security.apply(Session.all(user), p.id()));
          }
        });
    test(
        "Memento restores through a fresh preview",
        () -> {
          try (Env e = new Env()) {
            String id = e.app.security.snapshot(ADMIN, "R001", "原始方案");
            e.app.security.apply(ADMIN, e.remove("R001", "asset:read").id());
            PermissionPreview restored = e.app.security.restorePreview(ADMIN, id);
            ok(
                !e.app.security.can(LIN, "asset:read", Target.asset("E001", "L001")),
                "restore preview committed prematurely");
            e.app.security.apply(ADMIN, restored.id());
            ok(
                e.app.security.can(LIN, "asset:read", Target.asset("E001", "L001")),
                "restoration failed");
          }
        });
    test(
        "Built-in identity protections",
        () -> {
          try (Env e = new Env()) {
            error("BUILTIN_ROLE", () -> e.app.security.deleteRole(ADMIN, "R001"));
            error("BUILTIN_PERMISSION", () -> e.app.security.deletePermission(ADMIN, "asset:read"));
          }
        });
    test(
        "Referenced custom permission cannot be deleted",
        () -> {
          try (Env e = new Env()) {
            e.app.security.permission(ADMIN, "custom:inspect", "自定义检查", "OPERATION");
            e.add("R001", "custom:inspect", Scope.ALL, "");
            error(
                "PERMISSION_IN_USE",
                () -> e.app.security.deletePermission(ADMIN, "custom:inspect"));
          }
        });
    test(
        "Duplicate user rejected without partial state",
        () -> {
          try (Env e = new Env()) {
            error(
                "DUPLICATE_USER",
                () ->
                    e.app.security.createUser(
                        ADMIN, "lin", "重名用户", "L001", "Test1234".toCharArray()));
            eq(e.count("app_user"), 6L);
          }
        });
    test(
        "Complete borrowing workflow",
        () -> {
          try (Env e = new Env()) {
            String id = e.app.lab.request(LIN, "E004", "课程实验");
            e.app.lab.approve(ZHOU, id);
            eq(e.app.lab.detail(LIN, id).status(), "APPROVED");
            e.app.lab.issue(ZHOU, id);
            eq(e.app.lab.detail(LIN, id).status(), "BORROWED");
            e.app.lab.giveBack(ZHOU, id);
            eq(e.app.lab.detail(LIN, id).status(), "RETURNED");
            ok(
                e.app.lab.consistency(AUDIT).stream().allMatch(x -> x.startsWith("通过")),
                "business inconsistency");
          }
        });
    test(
        "Applicant cannot approve own request",
        () -> {
          try (Env e = new Env()) {
            error("SELF_APPROVAL", () -> e.app.lab.approve(ZHOU, "B005"));
            eq(e.app.lab.detail(ZHOU, "B005").status(), "SUBMITTED");
          }
        });
    test(
        "Two approvals cannot reserve one asset",
        () -> {
          try (Env e = new Env()) {
            String second = e.app.lab.request(XIA, "E001", "另一项申请");
            e.app.lab.approve(ZHOU, "B001");
            error("ASSET_BUSY", () -> e.app.lab.approve(ZHOU, second));
            eq(e.app.lab.detail(XIA, second).status(), "SUBMITTED");
          }
        });
    test(
        "Cancel releases reserved equipment",
        () -> {
          try (Env e = new Env()) {
            e.app.lab.approve(ZHOU, "B001");
            e.app.lab.cancel(LIN, "B001");
            eq(
                e.app.lab.assets(LIN).stream()
                    .filter(a -> a.id().equals("E001"))
                    .findFirst()
                    .orElseThrow()
                    .status(),
                "AVAILABLE");
            error("INVALID_LOAN_STATE", () -> e.app.lab.cancel(LIN, "B001"));
          }
        });
    test(
        "Cannot cancel another applicant or issue before approval",
        () -> {
          try (Env e = new Env()) {
            error("OUT_OF_SCOPE", () -> e.app.lab.cancel(LIN, "B002"));
            error("INVALID_LOAN_STATE", () -> e.app.lab.issue(ZHOU, "B001"));
          }
        });
    test(
        "Cannot disable occupied equipment",
        () -> {
          try (Env e = new Env()) {
            error("ASSET_BUSY", () -> e.app.lab.assetStatus(CHEN, "E008", false));
          }
        });
    test(
        "Audit failure rolls business transaction back",
        () -> {
          try (Env e = new Env()) {
            e.app.database.tx(
                c -> {
                  Sql.update(
                      c,
                      "ALTER TABLE audit_entry ADD CONSTRAINT test_audit_failure"
                          + " CHECK(NOT(action_code='loan:apply' AND outcome='SUCCESS'))");
                  return null;
                });
            long before = e.count("loan");
            error("DATABASE_ERROR", () -> e.app.lab.request(LIN, "E004", "测试事务回滚"));
            eq(e.count("loan"), before);
            eq(
                e.app.database.tx(
                    c ->
                        Sql.number(
                            c,
                            "SELECT COUNT(*) FROM audit_entry WHERE action_code='loan:apply' AND"
                                + " outcome='FAILED'")),
                1L);
          }
        });
    test(
        "Background execution leaves foreground usable",
        () -> {
          Pause p = new Pause(false);
          try (Env e = new Env(p)) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            p.ready();
            long start = System.nanoTime();
            eq(e.app.lab.assets(LIN).size(), 12);
            ok(
                System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2),
                "foreground blocked by worker");
            eq(e.app.jobs.detail(LIN, id).status(), "RUNNING");
            p.release.countDown();
            eq(e.waitJob(id).status(), "SUCCEEDED");
          }
        });
    test(
        "Task identity survives foreground account switch",
        () -> {
          Pause p = new Pause(false);
          try (Env e = new Env(p)) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            p.ready();
            e.app.security.login("chen", "Demo123!".toCharArray());
            p.release.countDown();
            eq(e.waitJob(id).status(), "SUCCEEDED");
            Path file = Path.of(e.app.jobs.result(LIN, id));
            try (CsvReader csv = new CsvReader(Files.newBufferedReader(file))) {
              csv.read();
              List<String> row;
              int n = 0;
              while ((row = csv.read()) != null) {
                eq(row.get(2), "U002");
                n++;
              }
              eq(n, 2);
            }
            error("OUT_OF_SCOPE", () -> e.app.jobs.detail(CHEN, id));
          }
        });
    test(
        "Cancellation at publication checkpoint",
        () -> {
          Pause p = new Pause(true);
          try (Env e = new Env(p)) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            p.ready();
            e.app.jobs.cancel(LIN, id);
            p.release.countDown();
            eq(e.waitJob(id).status(), "CANCELLED");
            ok(
                !Files.exists(e.root.resolve("exports").resolve(id + "-loans.csv")),
                "cancelled output published");
          }
        });
    test(
        "Failed cancellation audit rolls back cancellation intent",
        () -> {
          Pause p = new Pause(false);
          try (Env e = new Env(p)) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            p.ready();
            e.app.database.tx(
                c -> {
                  Sql.update(
                      c,
                      "ALTER TABLE audit_entry ADD CONSTRAINT cancel_audit_failure"
                          + " CHECK(NOT(action_code='job:cancel' AND outcome='SUCCESS'))");
                  return null;
                });
            error("DATABASE_ERROR", () -> e.app.jobs.cancel(LIN, id));
            eq(
                e.app.database.tx(
                    c ->
                        Sql.number(
                            c,
                            "SELECT COUNT(*) FROM background_job WHERE id=? AND"
                                + " cancel_requested=TRUE",
                            id)),
                0L);
            eq(
                e.app.database.tx(
                    c ->
                        Sql.number(
                            c,
                            "SELECT COUNT(*) FROM audit_entry WHERE action_code='job:cancel' AND"
                                + " outcome='FAILED'")),
                1L);
            p.release.countDown();
            eq(e.waitJob(id).status(), "SUCCEEDED");
            ok(
                Files.exists(Path.of(e.app.jobs.result(LIN, id))),
                "rolled-back cancel stopped publication");
          }
        });
    test(
        "Cancellation and publication races agree with committed intent",
        () -> {
          ExecutorService callers = Executors.newSingleThreadExecutor();
          try {
            for (int round = 0; round < 8; round++) {
              Pause p = new Pause(true);
              try (Env e = new Env(p)) {
                String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
                p.ready();
                CountDownLatch start = new CountDownLatch(1);
                Future<String> response =
                    callers.submit(
                        () -> {
                          if (!start.await(5, TimeUnit.SECONDS))
                            throw new AssertionError("race did not start");
                          try {
                            e.app.jobs.cancel(LIN, id);
                            return "ACCEPTED";
                          } catch (AppException error) {
                            return error.code();
                          }
                        });
                start.countDown();
                p.release.countDown();
                String answer = response.get(10, TimeUnit.SECONDS);
                boolean accepted = answer.equals("ACCEPTED");
                ok(
                    accepted || answer.equals("TASK_FINISHED"),
                    "unexpected cancellation response: " + answer);
                eq(e.waitJob(id).status(), accepted ? "CANCELLED" : "SUCCEEDED");
                eq(
                    e.app.database.tx(
                        c ->
                            Sql.number(
                                c,
                                "SELECT COUNT(*) FROM background_job WHERE id=? AND"
                                    + " cancel_requested=TRUE",
                                id)),
                    accepted ? 1L : 0L);
                eq(Files.exists(e.root.resolve("exports").resolve(id + "-loans.csv")), !accepted);
              }
            }
          } finally {
            callers.shutdownNow();
            ok(callers.awaitTermination(5, TimeUnit.SECONDS), "cancel caller did not finish");
          }
        });
    test(
        "Existing database upgrades cancellation intent without losing results",
        () -> {
          try (Env e = new Env()) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            eq(e.waitJob(id).status(), "SUCCEEDED");
            e.app.database.tx(
                c -> {
                  Sql.update(c, "ALTER TABLE background_job DROP COLUMN cancel_requested");
                  return null;
                });
            e.app.close();
            try (App reopened =
                new App(
                    e.root.resolve("database/labgate"),
                    e.root.resolve("exports"),
                    true,
                    e.clock,
                    JobHooks.NONE)) {
              eq(reopened.jobs.detail(LIN, id).status(), "SUCCEEDED");
              ok(
                  reopened.jobs.verifyResult(LIN, id).matches(),
                  "schema upgrade changed generated result");
              eq(
                  reopened.database.tx(
                      c ->
                          Sql.number(
                              c,
                              "SELECT COUNT(*) FROM background_job WHERE cancel_requested=TRUE")),
                  0L);
            }
          }
        });
    test(
        "Revocation prevents publication",
        () -> {
          Pause p = new Pause(true);
          try (Env e = new Env(p)) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            p.ready();
            e.app.security.apply(ADMIN, e.remove("R001", "report:export").id());
            p.release.countDown();
            eq(e.waitJob(id).status(), "FAILED");
            ok(
                !Files.exists(e.root.resolve("exports").resolve(id + "-loans.csv")),
                "revoked output published");
          }
        });
    test(
        "Completed report must be regenerated after policy change",
        () -> {
          try (Env e = new Env()) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            eq(e.waitJob(id).status(), "SUCCEEDED");
            ok(Files.exists(Path.of(e.app.jobs.result(LIN, id))), "result missing");
            e.app.security.createRole(ADMIN, "新的策略版本");
            error("RESULT_POLICY_CHANGED", () -> e.app.jobs.result(LIN, id));
          }
        });
    test(
        "Observer failure cannot undo committed task",
        () -> {
          try (Env e = new Env()) {
            e.app.events.subscribe(
                event -> {
                  throw new IllegalStateException("test observer failure");
                });
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            eq(e.waitJob(id).status(), "SUCCEEDED");
          }
        });
    test(
        "Task cancellation belongs to owner",
        () -> {
          Pause p = new Pause(false);
          try (Env e = new Env(p)) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            p.ready();
            error("OUT_OF_SCOPE", () -> e.app.jobs.cancel(XIA, id));
            p.release.countDown();
            eq(e.waitJob(id).status(), "SUCCEEDED");
            error("TASK_FINISHED", () -> e.app.jobs.cancel(LIN, id));
          }
        });
    test(
        "CSV import accepts BOM and quoted comma",
        () -> {
          try (Env e = new Env()) {
            Path file = e.csv("good.csv", "\uFEFF设备ID,设备名称,实验室ID\r\nETEST01,\"采集卡,备用\",L001\r\n");
            String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), file.toString());
            eq(e.waitAs(ZHOU, id).status(), "SUCCEEDED");
            eq(e.count("asset"), 13L);
            ok(
                e.app.lab.assets(LIN).stream().anyMatch(a -> a.name().equals("采集卡,备用")),
                "quoted field lost");
          }
        });
    test(
        "CSV import accepts BOM before quoted header fields",
        () -> {
          try (Env e = new Env()) {
            Path file =
                e.csv(
                    "quoted-header.csv",
                    "\uFEFF\"设备ID\",\"设备名称\",\"实验室ID\"\r\nEQUOTED001,\"实验板,备用\",L001\r\n");
            String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), file.toString());
            eq(e.waitAs(ZHOU, id).status(), "SUCCEEDED");
            eq(
                e.app.lab.assets(ZHOU).stream()
                    .filter(a -> a.id().equals("EQUOTED001"))
                    .findFirst()
                    .orElseThrow()
                    .name(),
                "实验板,备用");
          }
        });
    test(
        "CSV strips only an initial BOM and retains later field contents",
        () -> {
          try (CsvReader csv =
              new CsvReader(new StringReader("\uFEFF\"first\",x\r\n\"\uFEFFkept\",y\r\n"))) {
            eq(csv.read(), List.of("first", "x"));
            eq(csv.read(), List.of("\uFEFFkept", "y"));
            eq(csv.read(), null);
          }
          try (CsvReader csv = new CsvReader(new StringReader("\uFEFF"))) {
            eq(csv.read(), null);
          }
        });
    test(
        "CSV duplicate rolls back entire batch",
        () -> {
          try (Env e = new Env()) {
            Path file = e.csv("bad.csv", "设备ID,设备名称,实验室ID\nETEST02,新设备,L001\nE001,已存在,L001\n");
            String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), file.toString());
            eq(e.waitAs(ZHOU, id).status(), "FAILED");
            eq(e.count("asset"), 12L);
          }
        });
    test(
        "CSV scope violation leaves no partial import",
        () -> {
          try (Env e = new Env()) {
            Path file = e.csv("scope.csv", "设备ID,设备名称,实验室ID\nETEST03,设备一,L001\nETEST04,设备二,L002\n");
            String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), file.toString());
            eq(e.waitAs(ZHOU, id).status(), "FAILED");
            eq(e.count("asset"), 12L);
          }
        });
    test(
        "CSV malformed quote rejected",
        () -> {
          try (CsvReader c = new CsvReader(new StringReader("a,\"unterminated"))) {
            error("CSV_FORMAT", c::read);
          }
        });
    test(
        "CSV export protects formulas and preserves quoting",
        () -> {
          StringWriter w = new StringWriter();
          CsvWriter.row(w, "=1+1", "a,b", "x\"y");
          try (CsvReader c = new CsvReader(new StringReader(w.toString()))) {
            eq(c.read(), List.of("'=1+1", "a,b", "x\"y"));
          }
        });
    test(
        "Chinese terminal width",
        () -> {
          eq(labgate.cli.DisplayWidth.of("实验室A"), 7);
          eq(labgate.cli.DisplayWidth.of(labgate.cli.DisplayWidth.fit("设备借用管理", 8)), 8);
        });
    test(
        "Bounded queue rejects excess tasks with a failure record",
        () -> {
          Pause p = new Pause(false);
          try (Env e = new Env(p)) {
            for (int i = 0; i < 10; i++) e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            p.ready();
            error("TASK_QUEUE_FULL", () -> e.app.jobs.submit(LIN, new ExportTaskCreator(), ""));
            eq(e.count("background_job"), 11L);
            p.release.countDown();
          }
        });
    test(
        "Restart retains policy and identifies unfinished tasks",
        () -> {
          Path root;
          try (Env e = new Env()) {
            root = e.root;
            e.app.security.apply(ADMIN, e.remove("R001", "asset:read").id());
            e.app.database.tx(
                c -> {
                  Sql.update(
                      c,
                      "INSERT INTO"
                          + " background_job(id,owner_id,kind,status,processed,total,detail,result_path,created,updated,policy_revision)"
                          + " VALUES('JRECOVER','U002','EXPORT_LOANS','RUNNING',1,2,'处理中','',?,?,0)",
                      e.clock.instant().toString(),
                      e.clock.instant().toString());
                  return null;
                });
          }
          try (App reopened =
              new App(
                  root.resolve("database/labgate"),
                  root.resolve("exports"),
                  true,
                  Clock.systemUTC(),
                  JobHooks.NONE)) {
            error("MISSING_PERMISSION", () -> reopened.lab.assets(LIN));
            eq(reopened.jobs.detail(LIN, "JRECOVER").status(), "FAILED");
          }
        });
    test(
        "Wrong object type is not an authorization success",
        () -> {
          try (Env e = new Env()) {
            eq(
                e.app.security.explainTarget(ZHOU, "loan:approve", "asset", "E001").code(),
                "WRONG_TARGET_KIND");
          }
        });
    test(
        "Custom resource permissions retain target semantics",
        () -> {
          try (Env e = new Env()) {
            e.app.security.permission(ADMIN, "custom:device", "设备检查", "RESOURCE", "ASSET");
            e.add("R001", "custom:device", Scope.ASSET, "E001");
            ok(
                e.app.security.can(LIN, "custom:device", Target.asset("E001", "L001")),
                "specific custom resource denied");
            ok(
                !e.app.security.can(LIN, "custom:device", Target.asset("E002", "L001")),
                "custom permission leaked");
            error(
                "PERMISSION_IN_USE",
                () -> e.app.security.permission(ADMIN, "custom:device", "改变含义", "DATA", "LOAN"));
          }
        });
    test(
        "Password change checks old secret and keeps it out of audit",
        () -> {
          try (Env e = new Env()) {
            error(
                "PASSWORD_MISMATCH",
                () ->
                    e.app.security.changePassword(
                        LIN, "Wrong123".toCharArray(), "NewSecret123".toCharArray()));
            e.app.security.changePassword(
                LIN, "Demo123!".toCharArray(), "NewSecret123".toCharArray());
            error("LOGIN_FAILED", () -> e.app.security.login("lin", "Demo123!".toCharArray()));
            eq(e.app.security.login("lin", "NewSecret123".toCharArray()).userId(), "U002");
            String evidence =
                e.app.database.tx(
                    c ->
                        String.join(
                            "",
                            Sql.list(
                                c,
                                "SELECT reason || evidence FROM audit_entry",
                                r -> r.getString(1))));
            ok(!evidence.contains("NewSecret123"), "new credential leaked");
            ok(!evidence.contains("Demo123!"), "old credential leaked");
          }
        });
    test(
        "Complete policy evidence remains after preview is consumed",
        () -> {
          try (Env e = new Env()) {
            PermissionPreview preview = e.remove("R001", "asset:read");
            e.app.security.apply(ADMIN, preview.id());
            String evidence =
                e.app.database.tx(
                    c ->
                        Sql.string(
                            c,
                            "SELECT evidence FROM audit_entry WHERE action_code='policy:change'"
                                + " ORDER BY id DESC LIMIT 1"));
            ok(
                evidence.contains("变更前")
                    && evidence.contains("变更后")
                    && evidence.contains("asset:read"),
                "policy evidence missing");
            ok(!evidence.contains("password_hash"), "credentials in policy dump");
            long id =
                e.app.database.tx(
                    c ->
                        Sql.number(
                            c,
                            "SELECT MAX(id) FROM audit_entry WHERE action_code='policy:change'"));
            ok(
                e.app.security.auditDetail(AUDIT, id).get(7).equals(evidence),
                "persisted evidence inaccessible");
          }
        });
    test(
        "Denied decisions retain actual rule trace",
        () -> {
          try (Env e = new Env()) {
            error("OUT_OF_SCOPE", () -> e.app.lab.detail(LIN, "B002"));
            String trace =
                e.app.database.tx(
                    c ->
                        Sql.string(
                            c,
                            "SELECT evidence FROM audit_entry WHERE outcome='DENIED' ORDER BY id"
                                + " DESC LIMIT 1"));
            ok(trace.contains("loan:read") && trace.contains("拒绝"), "denial trace missing");
            ok(!trace.contains("操作职责分离约束满足"), "unexecuted rule claimed");
          }
        });
    test(
        "Terminal control and bidi text is rejected",
        () -> {
          error("INVALID_INPUT", () -> Checks.text("设备\u009b31m", "名称", 80));
          error("INVALID_INPUT", () -> Checks.text("设备\u202eabc", "名称", 80));
        });
    test(
        "Invalid startup options fail explicitly",
        () -> {
          error("ARGUMENT", () -> Options.parse(new String[] {"--root"}));
          error("ARGUMENT", () -> Options.parse(new String[] {"--unknown"}));
        });
    test(
        "Reduced session cannot fetch a broader pre-generated report",
        () -> {
          try (Env e = new Env()) {
            e.app.security.assign(ADMIN, "U003", "R001", true);
            String id = e.app.jobs.submit(ZHOU, new ExportTaskCreator(), "");
            eq(e.waitAs(ZHOU, id).status(), "SUCCEEDED");
            Session narrow = e.app.security.activate(ZHOU, Set.of("R001"));
            error("RESULT_ROLE_CHANGED", () -> e.app.jobs.result(narrow, id));
            ok(!e.app.jobs.result(ZHOU, id).isBlank(), "original roles lost result access");
          }
        });
    test(
        "Large CSV batch and full preview remain correct",
        () -> {
          try (Env e = new Env()) {
            StringBuilder csv = new StringBuilder("设备ID,设备名称,实验室ID\n");
            for (int i = 0; i < 5000; i++)
              csv.append("EBULK").append(i).append(",批量设备").append(i).append(",L001\n");
            String job =
                e.app.jobs.submit(
                    ZHOU, new ImportTaskCreator(), e.csv("bulk.csv", csv.toString()).toString());
            eq(e.waitAs(ZHOU, job).status(), "SUCCEEDED");
            eq(e.count("asset"), 5012L);
            long start = System.nanoTime();
            List<Grant> all = new ArrayList<>(e.grants("R001"));
            all.add(new Grant("R001", "asset:manage", Scope.ALL, ""));
            PermissionPreview preview = e.app.security.preview(ADMIN, "R001", all);
            eq(preview.changedDecisions(), 15036);
            ok(
                preview.affectedUsers().equals(Set.of("U002", "U003", "U004", "U006")),
                "bulk impact user set incorrect");
            System.out.println(
                "METRIC bulk-preview-ms="
                    + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
          }
        });
    test(
        "Concurrent approvals serialize without double allocation",
        () -> {
          try (Env e = new Env()) {
            String other = e.app.lab.request(XIA, "E001", "并发申请");
            ExecutorService workers = Executors.newFixedThreadPool(2);
            try {
              CountDownLatch go = new CountDownLatch(1);
              List<Future<Boolean>> results = new ArrayList<>();
              for (String id : List.of("B001", other))
                results.add(
                    workers.submit(
                        () -> {
                          go.await();
                          try {
                            e.app.lab.approve(ZHOU, id);
                            return true;
                          } catch (AppException expected) {
                            eq(expected.code(), "ASSET_BUSY");
                            return false;
                          }
                        }));
              go.countDown();
              int successes = 0;
              for (Future<Boolean> result : results)
                if (result.get(5, TimeUnit.SECONDS)) successes++;
              eq(successes, 1);
              ok(
                  e.app.lab.consistency(AUDIT).stream().allMatch(x -> x.startsWith("通过")),
                  "concurrent inventory mismatch");
            } finally {
              workers.shutdown();
              ok(workers.awaitTermination(5, TimeUnit.SECONDS), "test workers did not stop");
            }
          }
        });
    test(
        "Identical grants do not create an unnecessary policy version",
        () -> {
          try (Env e = new Env()) {
            long version = e.app.security.policy(ADMIN).version();
            error(
                "NO_POLICY_CHANGE", () -> e.app.security.preview(ADMIN, "R001", e.grants("R001")));
            eq(e.app.security.policy(ADMIN).version(), version);
          }
        });
    test(
        "Menu visibility and action authority remain separate",
        () -> {
          try (Env e = new Env()) {
            var cmd =
                labgate.cli.Menus.commands().stream()
                    .filter(c -> c.key().equals("1"))
                    .findFirst()
                    .orElseThrow();
            ok(cmd.visible(e.app.security.capabilities(LIN)), "initial menu hidden");
            e.app.security.apply(ADMIN, e.remove("R001", "menu:lab").id());
            ok(!cmd.visible(e.app.security.capabilities(LIN)), "revoked menu still discoverable");
            eq(e.app.lab.assets(LIN).size(), 12);
          }
        });
    test(
        "Pixel startup frames fit wide and compact terminals",
        () -> ok(labgate.cli.StartupPresentationTest.verify(), "startup wrapped or clipped"));
    refinements();
    helpAndGuidance();
    boundaryCases();
    System.out.println(
        "RESULT: " + passed + " passed, " + failed + " failed, " + assertions + " assertions");
    Files.createDirectories(Path.of("build"));
    Files.writeString(
        Path.of("build", "test-result.txt"),
        passed + " passed, " + failed + " failed, " + assertions + " assertions\n",
        StandardCharsets.UTF_8);
    if (failed > 0) System.exit(1);
  }

  private static void refinements() {
    test(
        "Committed work survives connection release failure",
        () -> ok(labgate.db.TransactionFailureTest.closeAfterCommit(), "committed result lost"));
    test(
        "Failed work confirms rollback",
        () -> ok(labgate.db.TransactionFailureTest.confirmedRollback(), "rollback not confirmed"));
    test(
        "Commit exception before driver commit remains explicit",
        () ->
            ok(labgate.db.TransactionFailureTest.uncertainCommit(false), "false rollback promise"));
    test(
        "Commit exception after actual commit is not called rollback",
        () ->
            ok(
                labgate.db.TransactionFailureTest.uncertainCommit(true),
                "actual commit misreported"));
    test(
        "Rollback failure retains primary and suppressed causes",
        () -> ok(labgate.db.TransactionFailureTest.rollbackFailure(), "rollback cause lost"));
    test(
        "Decorators compose without changing caller cells",
        () -> {
          StringWriter output = new StringWriter();
          CountingReportWriter rows =
              new CountingReportWriter(new FormulaSafeReportWriter(new CsvWriter(output)), 1);
          String[] values = {"=1+1", "逗号,引号\""};
          rows.writeRow("列一", "列二");
          rows.writeRow(values);
          rows.close();
          eq(rows.dataRows(), 1L);
          eq(values[0], "=1+1");
          try (CsvReader reader = new CsvReader(new StringReader(output.toString()))) {
            eq(reader.read(), List.of("列一", "列二"));
            eq(reader.read(), List.of("'=1+1", "逗号,引号\""));
          }
        });
    test(
        "Decorator count excludes unsuccessful writes",
        () -> {
          ReportWriter broken =
              new ReportWriter() {
                public void writeRow(String... values) throws IOException {
                  throw new IOException("write failed");
                }

                public void close() {}
              };
          try (CountingReportWriter rows = new CountingReportWriter(broken, 0)) {
            try {
              rows.writeRow("x");
              throw new AssertionError("expected I/O failure");
            } catch (IOException expected) {
              eq(rows.dataRows(), 0L);
            }
          }
        });
    test(
        "Export receipt matches actual authorized CSV bytes",
        () -> {
          try (Env e = new Env()) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            eq(e.waitJob(id).status(), "SUCCEEDED");
            ReportVerification r = e.app.jobs.verifyResult(LIN, id);
            ok(r.matches(), "valid report rejected");
            eq(r.receipt().dataRows(), 2L);
            eq(r.receipt().bytes(), Files.size(Path.of(e.app.jobs.result(LIN, id))));
            eq(e.count("export_receipt"), 1L);
            error("OUT_OF_SCOPE", () -> e.app.jobs.verifyResult(XIA, id));
          }
        });
    test(
        "Same-size report modification is detected and refused",
        () -> {
          try (Env e = new Env()) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            e.waitJob(id);
            Path file = Path.of(e.app.jobs.result(LIN, id));
            long bytes = Files.size(file);
            String changed = Files.readString(file, StandardCharsets.UTF_8).replace("B001", "B099");
            Files.writeString(file, changed, StandardCharsets.UTF_8);
            eq(Files.size(file), bytes);
            ok(!e.app.jobs.verifyResult(LIN, id).matches(), "modified report passed");
            error("RESULT_INTEGRITY", () -> e.app.jobs.result(LIN, id));
            ok(
                e.app.database.tx(
                        c ->
                            Sql.number(
                                c,
                                "SELECT COUNT(*) FROM audit_entry WHERE action_code='report:verify'"
                                    + " AND outcome='MISMATCH'"))
                    > 0,
                "verification evidence missing");
          }
        });
    test(
        "Missing report gives an actionable file error",
        () -> {
          try (Env e = new Env()) {
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            e.waitJob(id);
            Files.delete(Path.of(e.app.jobs.result(LIN, id)));
            error("RESULT_FILE_MISSING", () -> e.app.jobs.verifyResult(LIN, id));
          }
        });
    test(
        "Receipt and file remain verifiable after restart",
        () -> {
          Path root;
          String id;
          try (Env e = new Env()) {
            root = e.root;
            id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            e.waitJob(id);
          }
          try (App app =
              new App(
                  root.resolve("database/labgate"),
                  root.resolve("exports"),
                  true,
                  Clock.systemUTC(),
                  JobHooks.NONE)) {
            ok(app.jobs.verifyResult(LIN, id).matches(), "receipt did not persist");
          }
        });
    test(
        "Receipt failure rolls back publication and removes staged output",
        () -> {
          try (Env e = new Env()) {
            e.app.database.tx(
                c -> {
                  Sql.update(
                      c,
                      "ALTER TABLE export_receipt ADD CONSTRAINT reject_receipt"
                          + " CHECK(data_rows<0)");
                  return null;
                });
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            eq(e.waitJob(id).status(), "FAILED");
            e.app.jobs.close();
            eq(e.count("export_receipt"), 0L);
            ok(
                !Files.exists(e.root.resolve("exports").resolve(id + "-loans.csv")),
                "rolled-back publication survived");
          }
        });
    test(
        "Policy change during file verification prevents delivery",
        () -> {
          var ref = new java.util.concurrent.atomic.AtomicReference<Env>();
          JobHooks hooks =
              new JobHooks() {
                public void afterResultRead(String id) {
                  ref.get().app.security.createRole(ADMIN, "核验期间变更");
                }
              };
          try (Env e = new Env(hooks)) {
            ref.set(e);
            String id = e.app.jobs.submit(LIN, new ExportTaskCreator(), "");
            e.waitJob(id);
            error("RESULT_POLICY_CHANGED", () -> e.app.jobs.verifyResult(LIN, id));
          }
        });
    test(
        "Authorization comparison shares snapshot and has no business effect",
        () -> {
          try (Env e = new Env()) {
            long revision = e.app.security.policy(ADMIN).version();
            var r = e.app.security.compare(ADMIN, "U002", "U006", "loan:read", "loan", "B001");
            ok(r.leftDecision().allowed(), "owner denied");
            eq(r.rightDecision().code(), "OUT_OF_SCOPE");
            eq(r.leftDecision().policyVersion(), r.rightDecision().policyVersion());
            eq(e.app.security.policy(ADMIN).version(), revision);
            eq(e.app.lab.detail(LIN, "B001").status(), "SUBMITTED");
            error(
                "MISSING_PERMISSION",
                () ->
                    e.app.security.compare(LIN, "guess", "guess", "loan:read", "loan", "unknown"));
          }
        });
    test(
        "Comparison preserves self-approval and disabled-account rejection",
        () -> {
          try (Env e = new Env()) {
            var a = e.app.security.compare(ADMIN, "U003", "U004", "loan:approve", "loan", "B005");
            eq(a.leftDecision().code(), "SELF_APPROVAL");
            eq(a.rightDecision().code(), "OUT_OF_SCOPE");
            e.app.security.userEnabled(ADMIN, "U006", false);
            var b = e.app.security.compare(ADMIN, "U006", "U002", "loan:read", "loan", "B001");
            eq(b.leftDecision().trace().size(), 1);
            eq(b.leftDecision().code(), "ACCOUNT_DISABLED");
          }
        });
    test(
        "Invalid file path differs from executor overload",
        () -> {
          try (Env e = new Env()) {
            error(
                "IMPORT_PATH",
                () -> e.app.jobs.submit(ZHOU, new ImportTaskCreator(), "bad\u0000path"));
          }
        });
    test(
        "Malformed UTF-8 is identified in background results",
        () -> {
          try (Env e = new Env()) {
            Path file = e.root.resolve("bad-encoding.csv");
            Files.write(file, new byte[] {(byte) 0xc3});
            String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), file.toString());
            JobView result = e.waitAs(ZHOU, id);
            eq(result.status(), "FAILED");
            ok(result.detail().contains("UTF-8"), "unhelpful encoding error");
          }
        });
    test(
        "Suppressed audit failure reaches structured logs and request reference",
        () -> {
          List<LogRecord> logs = new java.util.concurrent.CopyOnWriteArrayList<>();
          Handler handler =
              new Handler() {
                public void publish(LogRecord r) {
                  logs.add(r);
                }

                public void flush() {}

                public void close() {}
              };
          AppLog.LOGGER.addHandler(handler);
          try (Env e = new Env()) {
            e.app.database.tx(
                c -> {
                  Sql.update(
                      c,
                      "ALTER TABLE audit_entry ADD CONSTRAINT reject_audit CHECK(outcome='NEVER')");
                  return null;
                });
            try {
              e.app.lab.approve(LIN, "B001");
              throw new AssertionError("expected deny");
            } catch (AppException error) {
              eq(error.code(), "MISSING_PERMISSION");
              ok(!error.reference().isEmpty(), "no operation reference");
              ok(error.getSuppressed().length > 0, "audit cause lost");
              ok(
                  logs.stream().anyMatch(r -> r.getThrown() == error),
                  "suppressed details not logged");
            }
          } finally {
            AppLog.LOGGER.removeHandler(handler);
          }
        });
    test(
        "All-role activation is validated and audited",
        () -> {
          try (Env e = new Env()) {
            ok(e.app.security.activateAll(LIN).allRoles(), "all-role state missing");
            ok(
                e.app.database.tx(
                        c ->
                            Sql.number(
                                c,
                                "SELECT COUNT(*) FROM audit_entry WHERE"
                                    + " action_code='session:activate'"))
                    == 1,
                "activation not audited");
            e.app.security.userEnabled(ADMIN, "U006", false);
            error("ACCOUNT_DISABLED", () -> e.app.security.activateAll(XIA));
          }
        });
    test(
        "Governance input error stays in current menu",
        () -> {
          try (Env e = new Env()) {
            String output = cli(e, "8\n99\n\n0\nq\n", false);
            ok(
                output.contains("INVALID_INPUT") && output.contains("回车返回权限治理"),
                "recovery context lost");
          }
        });
    test(
        "Unavailable database still offers a safe exit",
        () -> {
          try (Env e = new Env()) {
            String output = cli(e, "q\n", true);
            ok(output.contains("q 安全退出"), "exit path missing");
          }
        });
    test(
        "Logout audit failure does not trap the user",
        () -> {
          try (Env e = new Env()) {
            e.app.database.tx(
                c -> {
                  Sql.update(
                      c,
                      "ALTER TABLE audit_entry ADD CONSTRAINT reject_logout"
                          + " CHECK(action_code<>'logout')");
                  return null;
                });
            ok(cli(e, "q\n", false).contains("本机会话已结束"), "logout could not finish");
          }
        });
  }

  private static String cli(Env e, String input, boolean closeDatabase) {
    return cli(e, input, closeDatabase, ADMIN);
  }

  private static String cli(Env e, String input, boolean closeDatabase, Session initial) {
    InputStream originalInput = System.in;
    PrintStream originalOutput = System.out;
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    try (PrintStream captured = new PrintStream(output, true, StandardCharsets.UTF_8)) {
      System.setIn(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
      System.setOut(captured);
      var context = new labgate.cli.CliContext(e.app, new labgate.cli.ConsoleView(true), true);
      context.session = initial;
      if (closeDatabase) e.app.database.close();
      new labgate.cli.CommandLoop(context).run();
      ok(context.session == null, "foreground session was retained after exit");
      return output.toString(StandardCharsets.UTF_8);
    } finally {
      System.setIn(originalInput);
      System.setOut(originalOutput);
    }
  }

  /** 按合同边界分组，分别核对临界值的返回结果及失败后的持久化状态。 */
  private static void boundaryCases() {
    test(
        "口令长度下边界：7位拒绝、8位可校验",
        () -> {
          error("PASSWORD_LENGTH", () -> Passwords.hash("p".repeat(7).toCharArray()));
          char[] value = "p".repeat(8).toCharArray();
          String hash = Passwords.hash(value);
          ok(Passwords.verify(value, hash), "8位口令校验失败");
        });
    test(
        "口令长度上边界：128位可校验、129位拒绝",
        () -> {
          char[] value = "p".repeat(128).toCharArray();
          ok(Passwords.verify(value, Passwords.hash(value)), "128位口令校验失败");
          error("PASSWORD_LENGTH", () -> Passwords.hash("p".repeat(129).toCharArray()));
        });
    test(
        "必填文本的空值、空串与纯空白",
        () -> {
          error("INVALID_INPUT", () -> Checks.text(null, "设备名称", 80));
          error("INVALID_INPUT", () -> Checks.text("", "设备名称", 80));
          error("INVALID_INPUT", () -> Checks.text(" \t　", "设备名称", 80));
        });
    test(
        "设备名称长度79、80、81的临界值",
        () -> {
          eq(Checks.text("设".repeat(79), "设备名称", 80).length(), 79);
          eq(Checks.text("设".repeat(80), "设备名称", 80).length(), 80);
          error("INVALID_INPUT", () -> Checks.text("设".repeat(81), "设备名称", 80));
        });
    test(
        "权限编码长度2、3、60、61的临界值",
        () -> {
          error("INVALID_CODE", () -> Checks.code("ab"));
          eq(Checks.code("a:b"), "a:b");
          eq(Checks.code("a".repeat(60)).length(), 60);
          error("INVALID_CODE", () -> Checks.code("a".repeat(61)));
        });
    test(
        "权限编码的首字符与分隔符约束",
        () -> {
          for (String code : List.of("1ab", "Abc", "a b", "a/b"))
            error("INVALID_CODE", () -> Checks.code(code));
        });
    test(
        "CSV单元格4096与4097字符的边界",
        () -> {
          try (CsvReader csv = new CsvReader(new StringReader("x".repeat(4096)))) {
            eq(csv.read().get(0).length(), 4096);
            eq(csv.read(), null);
          }
          try (CsvReader csv = new CsvReader(new StringReader("x".repeat(4097)))) {
            error("CSV_LIMIT", csv::read);
          }
        });
    test(
        "CSV列数100与101覆盖文件结束和两种换行",
        () -> {
          for (String ending : List.of("", "\n", "\r\n")) {
            try (CsvReader csv =
                new CsvReader(new StringReader(String.join(",", Collections.nCopies(100, "x")) + ending))) {
              eq(csv.read().size(), 100);
              eq(csv.read(), null);
            }
            try (CsvReader csv =
                new CsvReader(new StringReader(String.join(",", Collections.nCopies(101, "x")) + ending))) {
              error("CSV_LIMIT", csv::read);
            }
          }
        });
    test(
        "空CSV文件按表头错误结束且台账保持原值",
        () -> {
          try (Env e = new Env()) {
            boundaryImportFailure(e, e.csv("空文件.csv", ""), "CSV_HEADER");
          }
        });
    test(
        "仅含表头的CSV按空批次结束且台账保持原值",
        () -> {
          try (Env e = new Env()) {
            boundaryImportFailure(e, e.csv("仅表头.csv", "设备ID,设备名称,实验室ID\n"), "EMPTY_IMPORT");
          }
        });
    test(
        "CSV恰好20000行可完整提交",
        () -> {
          try (Env e = new Env()) {
            Path file = boundaryCsv(e, 20_000);
            String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), file.toString());
            JobView job = boundaryFinished(e, id);
            eq(job.status(), "SUCCEEDED");
            eq(job.processed(), 20_000L);
            eq(job.total(), 20_000L);
            eq(e.count("asset"), 20_012L);
            eq(e.app.database.tx(c -> Sql.number(c,
                "SELECT COUNT(*) FROM asset WHERE id IN('EB00001','EB20000')")), 2L);
          }
        });
    test(
        "CSV超过20000行整批拒绝",
        () -> {
          try (Env e = new Env()) {
            boundaryImportFailure(e, boundaryCsv(e, 20_001), "IMPORT_LIMIT");
          }
        });
    test(
        "CSV超过16MB按文件上限拒绝",
        () -> {
          try (Env e = new Env()) {
            Path file = e.root.resolve("超过文件上限.csv");
            try (RandomAccessFile data = new RandomAccessFile(file.toFile(), "rw")) {
              data.setLength(16_000_001);
            }
            boundaryImportFailure(e, file, "IMPORT_FILE");
          }
        });
    for (int seconds : new int[] {299, 300, 301}) {
      test(
          "预演截止时刻边界：经过" + seconds + "秒",
          () -> {
            try (Env e = new Env()) {
              PermissionPreview preview = e.remove("R001", "loan:read");
              long version = e.app.security.policy(ADMIN).version();
              e.clock.advance(seconds);
              if (seconds < 300) {
                e.app.security.apply(ADMIN, preview.id());
                eq(e.app.security.policy(ADMIN).version(), version + 1);
                eq(e.grants("R001"), preview.after());
              } else {
                error("PREVIEW_EXPIRED", () -> e.app.security.apply(ADMIN, preview.id()));
                eq(e.app.security.policy(ADMIN).version(), version);
                eq(e.grants("R001"), preview.before());
              }
            }
          });
    }
    test(
        "短口令更新失败后原口令及校验值仍有效",
        () -> {
          try (Env e = new Env()) {
            String before = e.app.database.tx(c ->
                Sql.string(c, "SELECT password_hash FROM app_user WHERE id='U002'"));
            error("PASSWORD_LENGTH", () -> e.app.security.changePassword(
                LIN, "Demo123!".toCharArray(), "p".repeat(7).toCharArray()));
            eq(e.app.security.login("lin", "Demo123!".toCharArray()).userId(), "U002");
            eq(e.app.database.tx(c ->
                Sql.string(c, "SELECT password_hash FROM app_user WHERE id='U002'")), before);
          }
        });
  }

  /** 大批次使用独立文件和设备编号，便于同时核对首尾记录与总数量。 */
  private static Path boundaryCsv(Env e, int rows) throws IOException {
    Path path = e.root.resolve("边界台账-" + rows + ".csv");
    try (BufferedWriter csv = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
      csv.write("设备ID,设备名称,实验室ID\n");
      for (int i = 1; i <= rows; i++)
        csv.write(String.format(Locale.ROOT, "EB%05d,边界设备%d,L001\n", i, i));
    }
    return path;
  }

  private static JobView boundaryFinished(Env e, String id) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (System.nanoTime() < deadline) {
      JobView job = e.app.jobs.detail(ZHOU, id);
      if (job.terminal()) return job;
      Thread.sleep(20);
    }
    throw new AssertionError("边界导入任务在30秒内未结束：" + id);
  }

  /** 拒绝路径同时核对任务状态、审计错误码和实际数据库，覆盖部分入库风险。 */
  private static void boundaryImportFailure(Env e, Path file, String code) throws Exception {
    String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), file.toString());
    eq(boundaryFinished(e, id).status(), "FAILED");
    String reason = e.app.database.tx(c -> Sql.string(c,
        "SELECT reason FROM audit_entry WHERE target_id=? AND action_code='task:finish' ORDER BY id DESC LIMIT 1", id));
    ok(reason.startsWith(code + " · "), "导入失败原因与预期不符：" + reason);
    eq(e.count("asset"), 12L);
  }

  private static void helpAndGuidance() {
    test(
        "Built-in help and offline source contain complete topics",
        () -> {
          var topics = labgate.cli.HelpCatalog.all();
          eq(topics.size(), 13);
          eq(topics.stream().map(labgate.cli.HelpCatalog.Topic::id).distinct().count(), 13L);
          ok(
              labgate.cli.HelpCatalog.search("result_integrity").stream()
                  .anyMatch(t -> t.id().equals("export")),
              "error-code search missing");
          eq(labgate.cli.HelpCatalog.search(".*").size(), 0);
        });
    test(
        "Help recommendations follow actual action and menu visibility",
        () -> {
          try (Env e = new Env()) {
            var reader =
                labgate.cli.HelpCatalog.recommended(e.app.security.capabilities(LIN), true, true);
            ok(
                reader.stream().anyMatch(t -> t.id().equals("borrow")),
                "borrow guide not recommended");
            ok(
                reader.stream().noneMatch(t -> t.id().equals("governance")),
                "admin guide incorrectly recommended");
            e.app.security.apply(ADMIN, e.remove("R001", "menu:lab").id());
            var hidden =
                labgate.cli.HelpCatalog.recommended(e.app.security.capabilities(LIN), true, true);
            ok(
                hidden.stream().noneMatch(t -> Set.of("borrow", "export").contains(t.id())),
                "help ignored menu revocation");
            ok(
                labgate.cli.HelpCatalog.recommended(Set.of(), false, false).stream()
                    .noneMatch(t -> t.id().equals("accounts")),
                "demo accounts recommended in formal space");
          }
        });
    test(
        "Inline field help preserves pending input and literal free text",
        () -> {
          InputStream originalInput = System.in;
          PrintStream originalOutput = System.out;
          ByteArrayOutputStream output = new ByteArrayOutputStream();
          try (PrintStream captured = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setIn(new ByteArrayInputStream("?\nB001\n?\n".getBytes(StandardCharsets.UTF_8)));
            System.setOut(captured);
            var view = new labgate.cli.ConsoleView(true);
            eq(view.ask("申请 ID"), "B001");
            eq(view.ask("设备名称"), "?");
            ok(output.toString(StandardCharsets.UTF_8).contains("不能混用"), "context hint missing");
          } finally {
            System.setIn(originalInput);
            System.setOut(originalOutput);
          }
        });
    test(
        "Guest can search help without a database connection",
        () -> {
          try (Env e = new Env()) {
            String output = cli(e, "h\n/RESULT_INTEGRITY\n1\n0\n0\n0\n", true, null);
            ok(output.contains("帮助中心") && output.contains("生成报告与核验文件"), "guest help missing");
            ok(!output.contains("DATABASE_UNAVAILABLE"), "help attempted to query database");
          }
        });
    test(
        "Help reading preserves session and policy state",
        () -> {
          try (Env e = new Env()) {
            long version = e.app.security.policy(ADMIN).version();
            String output = cli(e, "h\n0\nq\n", false);
            ok(output.contains("授权变更、预演与恢复"), "admin recommendation missing");
            eq(e.app.security.policy(ADMIN).version(), version);
          }
        });
    test(
        "Windows copied path with quotes and spaces imports normally",
        () -> {
          try (Env e = new Env()) {
            Path path = e.csv("含 空格的台账.csv", "设备ID,设备名称,实验室ID\nEQUOTED01,备用设备,L001\n");
            String id = e.app.jobs.submit(ZHOU, new ImportTaskCreator(), "\"" + path + "\"");
            eq(e.waitAs(ZHOU, id).status(), "SUCCEEDED");
            eq(e.count("asset"), 13L);
          }
        });
  }
}
