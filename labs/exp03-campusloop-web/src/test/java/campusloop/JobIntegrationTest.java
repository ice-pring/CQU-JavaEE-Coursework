package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.BusinessException;
import campusloop.authorization.*;
import campusloop.domain.OrderRecord;
import campusloop.jobs.*;
import campusloop.persistence.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

// 用真实数据库和文件验证身份固定、有界队列、竞争、恢复及下载凭据。
final class JobIntegrationTest {
  @TempDir static Path directory;
  private static Path baseline;
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC);
  private Database db;
  private JobService jobs;
  private ExportFiles files;
  private final AccessSubject buyer = subject(1, "MEMBER"), auditor = subject(8, "AUDITOR");

  private static AccessSubject subject(long id, String... roots) {
    return AccessSubject.session(id, Set.of(roots), UUID.randomUUID().toString());
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private static ExportRequest trades() {
    return new ExportRequest(ReportKind.TRADES, "all", "all", "all", "");
  }

  @BeforeAll
  static void seed() throws Exception {
    baseline = directory.resolve("baseline");
    try (var database = new Database(baseline)) {
      SeedData.initialize(database, CLOCK, true);
      ScopedPolicyFixture.install(database);
    }
  }

  @BeforeEach
  void setup() throws Exception {
    Path file = directory.resolve(key());
    Files.copy(Path.of(baseline + ".mv.db"), Path.of(file + ".mv.db"));
    db = new Database(file);
    files = new ExportFiles(directory.resolve(key()));
    jobs =
        new JobService(
            db,
            CLOCK,
            files,
            ReportWriterProvider.csv(),
            List.of(new TradeTaskCreator(), new AuditTaskCreator()));
  }

  @AfterEach
  void close() {
    if (jobs != null) jobs.close();
    if (db != null) db.close();
  }

  private void update(String sql, Object... args) {
    db.governance(
        c -> {
          Sql.update(c, sql, args);
          return null;
        });
  }

  private long scalar(String sql, Object... args) {
    return db.read(
        c -> {
          try (var s = Sql.prepare(c, sql, args);
              var r = s.executeQuery()) {
            r.next();
            return r.getLong(1);
          }
        });
  }

  private void fails(int status, org.junit.jupiter.api.function.Executable action) {
    assertEquals(status, assertThrows(BusinessException.class, action).getStatus());
  }

  private ExportJob done(AccessSubject actor, ExportRequest request) {
    long id = jobs.create(actor, request, key());
    jobs.processOne();
    ExportJob job = jobs.get(actor, id);
    assertEquals(JobStatus.SUCCEEDED, job.status(), job.message());
    return job;
  }

  private String csv(AccessSubject actor, long id) {
    try (var download = jobs.download(actor, id)) {
      return new String(download.content(), StandardCharsets.UTF_8);
    }
  }

  private void writers(ReportWriterProvider provider) {
    jobs.close();
    jobs =
        new JobService(
            db, CLOCK, files, provider, List.of(new TradeTaskCreator(), new AuditTaskCreator()));
  }

  private void dataset(int size) {
    jobs.close();
    jobs =
        new JobService(
            db,
            CLOCK,
            files,
            ReportWriterProvider.csv(),
            List.of(
                new TaskCreator() {
                  public ReportKind kind() {
                    return ReportKind.TRADES;
                  }

                  public ExportTask create(JobService service, ExportJob job) {
                    return new ExportTask(service, job) {
                      protected ExportDataset select(Connection c) {
                        return new ExportDataset(
                            List.of("内容"),
                            Collections.nCopies(size, List.of("中文")),
                            LocalDateTime.now(CLOCK));
                      }
                    };
                  }
                }));
  }

  private void grant(String scope, String reference) {
    update("DELETE FROM auth_grant WHERE role_code='AUDITOR' AND permission_code='order:read'");
    update("INSERT INTO auth_grant VALUES('AUDITOR','order:read',?,?)", scope, reference);
    update(
        "INSERT INTO auth_managed_campus SELECT 8,'虎溪校区' WHERE NOT EXISTS(SELECT 1 FROM"
            + " auth_managed_campus WHERE user_id=8 AND campus='虎溪校区')");
  }

  @ParameterizedTest
  @ValueSource(strings = {"OWN", "CAMPUS", "ITEM", "ALL"})
  void exportAndOrderPageUseSameScope(String scope) {
    grant(scope, "ITEM".equals(scope) ? "4" : "");
    new campusloop.application.OrderService(db, CLOCK).create(1, 1, 1, key());
    var expected = new OrderRepository(db).page(auditor, "all", "all", "", 1, true);
    var job = done(auditor, trades());
    @SuppressWarnings("unchecked")
    var records = (List<OrderRecord>) expected.get("items");
    String content = csv(auditor, job.id());
    assertEquals(((Number) expected.get("total")).intValue(), job.rowsDone());
    for (var order : records) assertTrue(content.contains("CL-%06d".formatted(order.id())));
    assertTrue(content.startsWith("\ufeff\"订单编号\""));
    assertEquals(job.byteSize(), content.getBytes(StandardCharsets.UTF_8).length);
    assertEquals(
        ExportFiles.sha256(FilesUnchecked.read(files.complete(job.token()))), job.sha256());
    assertEquals(0, scalar("SELECT COUNT(*) FROM job_slot WHERE job_id=?", job.id()));
    assertNotNull(job.sourceTime());
    assertNotNull(job.publishedRevision());
  }

  @Test
  void ownExportPreservesPersonalPerspectiveForBroadReader() {
    long own = new campusloop.application.OrderService(db, CLOCK).create(1, 1, 1, key());
    var ownJob = done(buyer, trades());
    assertTrue(csv(buyer, ownJob.id()).contains("CL-%06d".formatted(own)));
    var personal =
        done(auditor, new ExportRequest(ReportKind.TRADES, "personal", "all", "all", ""));
    assertEquals(0, personal.rowsDone());
    assertEquals(1, csv(auditor, personal.id()).lines().count());
  }

  @Test
  void auditExportUsesResultAndLiteralKeywordWithoutIncludingLongEvidence() {
    update(
        "INSERT INTO"
            + " auth_audit(actor_id,action,target_kind,target_id,result,policy_revision,request_id,summary,evidence,created_at)"
            + " VALUES(8,'test:export','SYSTEM',0,'DENIED',1,'csv-proof','审计%_测试','秘密完整证据',?)",
        LocalDateTime.now(CLOCK));
    var job = done(auditor, new ExportRequest(ReportKind.AUDIT, "all", "all", "DENIED", "%_"));
    assertEquals(1, job.rowsDone());
    String content = csv(auditor, job.id());
    assertTrue(content.contains("审计%_测试"));
    assertFalse(content.contains("秘密完整证据"));
    fails(
        403,
        () ->
            jobs.create(
                buyer, new ExportRequest(ReportKind.AUDIT, "all", "all", "all", ""), key()));
  }

  @Test
  void sameAccountConcurrentKeyIsAcceptedOnceAndConflictingContentIsRejected() throws Exception {
    String key = key();
    var pool = Executors.newFixedThreadPool(6);
    try {
      List<Future<Long>> requests = new ArrayList<>();
      CountDownLatch go = new CountDownLatch(1);
      for (int i = 0; i < 6; i++)
        requests.add(
            pool.submit(
                () -> {
                  go.await();
                  return jobs.create(buyer, trades(), key);
                }));
      go.countDown();
      Set<Long> ids = new HashSet<>();
      for (var f : requests) ids.add(f.get(10, TimeUnit.SECONDS));
      assertEquals(1, ids.size());
      assertEquals(1, scalar("SELECT COUNT(*) FROM background_job"));
      fails(
          409,
          () ->
              jobs.create(
                  buyer, new ExportRequest(ReportKind.TRADES, "buying", "all", "all", ""), key));
      assertEquals(1, scalar("SELECT COUNT(*) FROM auth_audit WHERE action='report:create'"));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void queueHasExactCapacityAndCancellationReleasesOneSlot() {
    List<Long> ids = new ArrayList<>();
    for (int i = 0; i < 10; i++) ids.add(jobs.create(buyer, trades(), key()));
    fails(503, () -> jobs.create(buyer, trades(), key()));
    assertEquals(10, scalar("SELECT COUNT(*) FROM background_job"));
    jobs.cancel(buyer, ids.get(0));
    assertEquals(JobStatus.CANCELLED, jobs.get(buyer, ids.get(0)).status());
    long replacement = jobs.create(buyer, trades(), key());
    assertTrue(replacement > 0);
    assertEquals(10, scalar("SELECT COUNT(*) FROM job_slot WHERE job_id IS NOT NULL"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "bad key has spaces.....", "短", "../012345678901234567890"})
  void invalidSubmissionKeysHaveNoDatabaseSideEffect(String value) {
    fails(400, () -> jobs.create(buyer, trades(), value));
    assertEquals(0, scalar("SELECT COUNT(*) FROM background_job"));
  }

  @Test
  void invalidFiltersAreRejectedBeforeQueueing() {
    fails(400, () -> new ExportRequest(ReportKind.TRADES, "all", "wrong", "all", ""));
    fails(400, () -> new ExportRequest(ReportKind.AUDIT, "all", "all", "wrong", ""));
    fails(400, () -> new ExportRequest(ReportKind.TRADES, "all", "all", "all", "中".repeat(81)));
    assertEquals(
        new ExportRequest(ReportKind.TRADES, "all", "all", "all", "相机"),
        new ExportRequest(ReportKind.TRADES, "all", "all", "DENIED", " 相机 "));
  }

  @Test
  void jobHistoryStatusCancellationAndDownloadRemainOwnerBound() {
    long id = jobs.create(buyer, trades(), key());
    var other = subject(2, "MEMBER");
    fails(404, () -> jobs.get(other, id));
    fails(404, () -> jobs.cancel(other, id));
    fails(404, () -> jobs.download(other, id));
    fails(404, () -> new JobViews(db, jobs).overview(other, 1, id));
    assertEquals(0L, new JobViews(db, jobs).overview(other, 1, null).get("total"));
    fails(403, () -> jobs.get(subject(1), id));
  }

  @Test
  void roleRevokedBeforeStartCannotBeReplacedByLaterEquivalentRole() {
    long id = jobs.create(auditor, trades(), key());
    update("DELETE FROM auth_user_role WHERE user_id=8 AND role_code='AUDITOR'");
    update("INSERT INTO auth_user_role VALUES(8,'ADMIN')");
    jobs.processOne();
    var current = jobs.get(subject(8, "ADMIN"), id);
    assertEquals(JobStatus.STALE, current.status());
    assertFalse(files.existsComplete(current.token()));
  }

  @Test
  void roleNameChangeAndUnrelatedPolicyRevisionKeepEquivalentScope() {
    long id = jobs.create(auditor, trades(), key());
    update("UPDATE auth_role SET label='资料查阅员' WHERE code='AUDITOR'");
    update("UPDATE auth_policy SET revision=revision+1");
    jobs.processOne();
    var job = jobs.get(auditor, id);
    assertEquals(JobStatus.SUCCEEDED, job.status());
    assertTrue(job.publishedRevision() > job.policyRevision());
  }

  private void pausedDuringWrite(java.util.function.LongConsumer mutation, JobStatus expected)
      throws Exception {
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    writers(
        output ->
            new ReportWriter() {
              final ReportWriter delegate = ReportWriterProvider.csv().create(output);

              public void header(List<String> cells) throws IOException {
                delegate.header(cells);
                entered.countDown();
                try {
                  if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("测试释放超时");
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  throw new IOException(e);
                }
              }

              public void row(List<String> cells) throws IOException {
                delegate.row(cells);
              }

              public void close() throws IOException {
                delegate.close();
              }
            });
    long id = jobs.create(buyer, trades(), key());
    var pool = Executors.newSingleThreadExecutor();
    try {
      var work = pool.submit(() -> jobs.processOne());
      assertTrue(entered.await(10, TimeUnit.SECONDS));
      // 若文件I/O错误地持有治理门控，这里的治理事务会超时，形成实际死锁证据。
      mutation.accept(id);
      release.countDown();
      work.get(10, TimeUnit.SECONDS);
      var job = jobs.get(buyer, id);
      assertEquals(expected, job.status(), job.message());
      assertFalse(files.existsPart(job.token()));
      assertFalse(files.existsComplete(job.token()));
      assertEquals(0, scalar("SELECT COUNT(*) FROM job_slot WHERE job_id=?", id));
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }

  @Test
  void cancellationDuringFileWritingStopsAtCheckpointAndCleansArtifact() throws Exception {
    pausedDuringWrite(id -> jobs.cancel(buyer, id), JobStatus.CANCELLED);
  }

  @Test
  void permissionRevokedDuringFileWritingStopsPublication() throws Exception {
    pausedDuringWrite(
        id ->
            update(
                "DELETE FROM auth_grant WHERE role_code='MEMBER' AND"
                    + " permission_code='report:export'"),
        JobStatus.STALE);
  }

  @Test
  void publishedFileRequiresBothFixedAndCurrentRequestScopes() {
    var job = done(auditor, trades());
    update("INSERT INTO auth_user_role VALUES(8,'MEMBER')");
    fails(403, () -> jobs.download(subject(8, "MEMBER"), job.id()));
    try (var result = jobs.download(auditor, job.id())) {
      assertEquals(job.sha256(), result.sha256());
    }
    grant("CAMPUS", "");
    fails(403, () -> jobs.download(auditor, job.id()));
    assertEquals(JobStatus.SUCCEEDED, jobs.get(auditor, job.id()).status());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void missingAndSameSizeTamperedFilesAreDetected(boolean missing) throws Exception {
    var job = done(buyer, trades());
    Path file = files.complete(job.token());
    if (missing) Files.delete(file);
    else {
      byte[] bytes = Files.readAllBytes(file);
      bytes[bytes.length - 3] ^= 1;
      Files.write(file, bytes);
    }
    fails(409, () -> jobs.download(buyer, job.id()));
    assertEquals(JobStatus.CORRUPT, jobs.get(buyer, job.id()).status());
    assertEquals(job.sha256(), jobs.get(buyer, job.id()).sha256());
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM auth_audit WHERE action='report:verify' AND target_id=?",
            job.id()));
  }

  @Test
  void fourDownloadLeasesBoundActualTransferLifetimeAndCanRetry() {
    var job = done(buyer, trades());
    List<JobService.Download> leases = new ArrayList<>();
    try {
      for (int i = 0; i < 4; i++) leases.add(jobs.download(buyer, job.id()));
      fails(503, () -> jobs.download(buyer, job.id()));
      leases.get(0).close();
      leases.get(0).close();
      try (var retry = jobs.download(buyer, job.id())) {
        assertEquals(job.byteSize(), retry.content().length);
      }
    } finally {
      leases.forEach(JobService.Download::close);
    }
    assertTrue(files.existsComplete(job.token()));
  }

  @Test
  void repeatedPublicationAndUnknownResultReconciliationDoNotDuplicateSuccess() {
    var job = done(buyer, trades());
    jobs.publish(job);
    jobs.uncertain(job);
    jobs.stop(job, JobStatus.FAILED, "迟到的失败");
    assertEquals(JobStatus.SUCCEEDED, jobs.get(buyer, job.id()).status());
    assertTrue(files.existsComplete(job.token()));
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM auth_audit WHERE action='report:publish' AND target_id=?",
            job.id()));
    fails(409, () -> jobs.cancel(buyer, job.id()));
  }

  private ExportJob prepared(boolean complete) throws Exception {
    long id = jobs.create(buyer, trades(), key());
    var job = jobs.get(buyer, id);
    update(
        "UPDATE background_job SET status='RUNNING',started_at=? WHERE id=?",
        LocalDateTime.now(CLOCK),
        id);
    jobs.rowsReady(job, 1, LocalDateTime.now(CLOCK));
    byte[] content = "\ufeff\"列\"\r\n\"测试\"\r\n".getBytes(StandardCharsets.UTF_8);
    try (var output = files.open(job.token())) {
      output.write(content);
    }
    jobs.prepare(job, new PreparedExport(1, content.length, ExportFiles.sha256(content)));
    if (complete) files.publish(job.token());
    return jobs.get(buyer, id);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void restartRecoversPreparedPartOrMovedFileExactlyOnce(boolean moved) throws Exception {
    var job = prepared(moved);
    writers(ReportWriterProvider.csv());
    jobs.recover();
    jobs.recover();
    assertEquals(JobStatus.SUCCEEDED, jobs.get(buyer, job.id()).status());
    assertTrue(csv(buyer, job.id()).contains("测试"));
    assertFalse(files.existsPart(job.token()));
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM auth_audit WHERE action='report:publish' AND target_id=?",
            job.id()));
  }

  @Test
  void restartMarksHalfWrittenRunningJobInterruptedAndKeepsQueuedWork() throws Exception {
    long abandoned = jobs.create(buyer, trades(), key()),
        queued = jobs.create(buyer, trades(), key());
    var job = jobs.get(buyer, abandoned);
    update("UPDATE background_job SET status='RUNNING' WHERE id=?", abandoned);
    try (var output = files.open(job.token())) {
      output.write(1);
    }
    writers(ReportWriterProvider.csv());
    jobs.recover();
    assertEquals(JobStatus.INTERRUPTED, jobs.get(buyer, abandoned).status());
    assertFalse(files.existsPart(job.token()));
    jobs.processOne();
    assertEquals(JobStatus.SUCCEEDED, jobs.get(buyer, queued).status());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void recoveryRejectsCorruptPreparedFilesIncludingMovedFile(boolean moved) throws Exception {
    var job = prepared(moved);
    Path path = moved ? files.complete(job.token()) : files.part(job.token());
    byte[] content = Files.readAllBytes(path);
    content[content.length - 3] ^= 1;
    Files.write(path, content);
    jobs.recover();
    assertEquals(JobStatus.CORRUPT, jobs.get(buyer, job.id()).status());
    assertEquals(0, scalar("SELECT COUNT(*) FROM job_slot WHERE job_id=?", job.id()));
  }

  @RepeatedTest(5)
  void cancellationAndPublicationHaveOneSerializedWinner() throws Exception {
    var job = prepared(true);
    var pool = Executors.newFixedThreadPool(2);
    CountDownLatch go = new CountDownLatch(1);
    try {
      var publication =
          pool.submit(
              () -> {
                go.await();
                try {
                  jobs.publish(job);
                } catch (JobStopped stopped) {
                  jobs.stop(job, stopped.status(), stopped.getMessage());
                }
                return null;
              });
      var cancellation =
          pool.submit(
              () -> {
                go.await();
                try {
                  jobs.cancel(buyer, job.id());
                } catch (BusinessException conflict) {
                  assertEquals(409, conflict.getStatus());
                }
                return null;
              });
      go.countDown();
      publication.get(10, TimeUnit.SECONDS);
      cancellation.get(10, TimeUnit.SECONDS);
      var current = jobs.get(buyer, job.id());
      assertTrue(Set.of(JobStatus.SUCCEEDED, JobStatus.CANCELLED).contains(current.status()));
      assertEquals(current.status() == JobStatus.SUCCEEDED, files.existsComplete(job.token()));
      assertEquals(0, scalar("SELECT COUNT(*) FROM job_slot WHERE job_id=?", job.id()));
    } finally {
      pool.shutdownNow();
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 20000, 20001})
  void rowCountBoundaryHasNoSilentTruncation(int rows) {
    dataset(rows);
    long id = jobs.create(buyer, trades(), key());
    jobs.processOne();
    var job = jobs.get(buyer, id);
    if (rows <= 20000) {
      assertEquals(JobStatus.SUCCEEDED, job.status(), job.message());
      assertEquals(rows, job.rowsDone());
    } else {
      assertEquals(JobStatus.FAILED, job.status());
      assertTrue(job.message().contains("20000"));
      assertFalse(files.existsComplete(job.token()));
    }
  }

  @Test
  void partialWriterFailureRemovesFileAndReleasesSlot() {
    writers(
        output ->
            new ReportWriter() {
              public void header(List<String> cells) throws IOException {
                output.write("partial".getBytes(StandardCharsets.UTF_8));
                throw new IOException("测试磁盘写入失败");
              }

              public void row(List<String> cells) {}

              public void close() throws IOException {
                output.close();
              }
            });
    long id = jobs.create(buyer, trades(), key());
    jobs.processOne();
    var job = jobs.get(buyer, id);
    assertEquals(JobStatus.FAILED, job.status());
    assertEquals(0, job.rowsDone());
    assertFalse(files.existsPart(job.token()));
    assertEquals(0, scalar("SELECT COUNT(*) FROM job_slot WHERE job_id=?", id));
  }

  @Test
  void utf8CsvEscapesQuotesCommaAndMultilineAndCountsSuccessfulRows() throws Exception {
    var output = new ByteArrayOutputStream();
    var writer = new CountingReportWriter(ReportWriterProvider.csv().create(output));
    writer.header(List.of("名称", "描述"));
    writer.row(List.of("相机,镜头", "有\"引号\"\r\n换行"));
    writer.close();
    assertEquals(
        "\ufeff\"名称\",\"描述\"\r\n\"相机,镜头\",\"有\"\"引号\"\"\r\n换行\"\r\n",
        output.toString(StandardCharsets.UTF_8));
    assertEquals(1, writer.rows());
    var failure =
        new CountingReportWriter(
            new ReportWriter() {
              public void header(List<String> cells) {}

              public void row(List<String> cells) throws IOException {
                throw new IOException("失败行");
              }

              public void close() {}
            });
    assertThrows(IOException.class, () -> failure.row(List.of("x")));
    assertEquals(0, failure.rows());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"=SUM(1,2)", " +1", "-2", "@A1", "＝1", "＋1", "－1", "＠A1", "\t文本", "\r文本", "\n文本"})
  void formulaLikeCellsAreExportedAsQuotedLiteralText(String cell) throws Exception {
    var output = new ByteArrayOutputStream();
    try (var writer = ReportWriterProvider.csv().create(output)) {
      writer.row(List.of(cell));
    }
    assertEquals("\ufeff\"\t" + cell + "\"\r\n", output.toString(StandardCharsets.UTF_8));
  }

  @Test
  void fileSizeLimitAcceptsExactBoundaryRejectsOneExtraByteAndTraversal() throws Exception {
    String token = key();
    try (var output = files.open(token)) {
      output.write(new byte[ExportFiles.MAX_BYTES]);
      assertThrows(IOException.class, () -> output.write(1));
    }
    assertEquals(ExportFiles.MAX_BYTES, Files.size(files.part(token)));
    files.discard(token);
    assertThrows(IllegalArgumentException.class, () -> files.part("../outside"));
  }

  @Test
  void consistencyTreeLocatesSlotReceiptAndMissingArtifact() throws Exception {
    var job = done(buyer, trades());
    var initial =
        db.snapshot(
            c ->
                new campusloop.reliability.ConsistencyChecks(files)
                    .inspect(c, LocalDateTime.now(CLOCK)));
    assertEquals(23, initial.size());
    assertTrue(initial.stream().allMatch(f -> "OK".equals(f.severity())));
    update("UPDATE job_slot SET job_id=? WHERE slot_no=1", job.id());
    update("UPDATE background_job SET rows_done=total_rows+1 WHERE id=?", job.id());
    Files.delete(files.complete(job.token()));
    var broken =
        db.snapshot(
            c ->
                new campusloop.reliability.ConsistencyChecks(files)
                    .inspect(c, LocalDateTime.now(CLOCK)));
    assertEquals(
        Set.of("export-slot", "export-receipt", "export-file"),
        broken.stream()
            .filter(f -> "ERROR".equals(f.severity()))
            .map(campusloop.reliability.ConsistencyChecks.Finding::code)
            .collect(java.util.stream.Collectors.toSet()));
    assertTrue(
        broken.stream()
            .filter(f -> "ERROR".equals(f.severity()))
            .allMatch(f -> f.samples().equals("#" + job.id())));
  }

  @Test
  void byteCountCheckAndContentHashCheckHaveDistinctResponsibilities() throws Exception {
    var job = done(buyer, trades());
    var path = files.complete(job.token());
    byte[] bytes = Files.readAllBytes(path);
    bytes[bytes.length - 3] ^= 1;
    Files.write(path, bytes);
    var check =
        db
            .snapshot(
                c ->
                    new campusloop.reliability.ConsistencyChecks(files)
                        .inspect(c, LocalDateTime.now(CLOCK)))
            .stream()
            .filter(f -> "export-file".equals(f.code()))
            .findFirst()
            .orElseThrow();
    assertEquals("OK", check.severity());
    fails(409, () -> jobs.download(buyer, job.id()));
  }

  private static final class FilesUnchecked {
    static byte[] read(Path path) {
      try {
        return Files.readAllBytes(path);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }
}
