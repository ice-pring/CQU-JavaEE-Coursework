package campusloop.api;

import campusloop.application.BusinessException;
import campusloop.application.CampusAccounts;
import campusloop.authorization.*;
import campusloop.jobs.*;
import campusloop.persistence.GovernanceRepository;
import campusloop.persistence.OperationsRepository;
import campusloop.reliability.ConsistencyService;
import campusloop.reliability.NotificationEvents;
import campusloop.reliability.RuntimeMaintenance;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/work/admin")
class AdminController {
  private final CurrentActor actors;
  private final CampusAccounts accounts;
  private final GovernanceRepository views;
  private final GovernanceService governance;
  private final OperationsRepository operations;
  private final RuntimeMaintenance runtime;
  private final ConsistencyService checks;
  private final NotificationEvents notifications;
  private final JobViews jobViews;
  private final JobService jobs;

  AdminController(CurrentActor actors, CampusAccounts accounts, GovernanceRepository views,
      GovernanceService governance, OperationsRepository operations, RuntimeMaintenance runtime,
      ConsistencyService checks, NotificationEvents notifications, JobViews jobViews, JobService jobs) {
    this.actors = actors;
    this.accounts = accounts;
    this.views = views;
    this.governance = governance;
    this.operations = operations;
    this.runtime = runtime;
    this.checks = checks;
    this.notifications = notifications;
    this.jobViews = jobViews;
    this.jobs = jobs;
  }

  @PostMapping("/students")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String, String> student(@Valid @RequestBody Student form, Authentication auth, HttpServletRequest req) {
    return Map.of("credential", accounts.addStudent(actors.subject(auth, req), form.number(), form.name(), form.campus()));
  }

  @PostMapping("/staff")
  @ResponseStatus(HttpStatus.CREATED)
  void staff(@Valid @RequestBody Staff form, Authentication auth, HttpServletRequest req) {
    accounts.addStaff(actors.subject(auth, req), form.username(), form.name(), form.kind(), form.password());
  }

  @GetMapping("/governance")
  Map<String, Object> governance(@RequestParam(defaultValue = "") String role, @RequestParam(defaultValue = "0") long user,
      @RequestParam(defaultValue = "1") int page, Authentication auth, HttpServletRequest req) {
    var view = views.overview(actors.subject(auth, req), role, user, page);
    view.put("permissions", Arrays.stream(Permission.values())
        .map(value -> Map.of("code", value.code(), "label", value.getLabel(), "kind", value.kind())).toList());
    return view;
  }

  // 根据请求选择账号、角色或恢复方案，预演结果供管理员核对后确认。
  @PostMapping("/governance/preview")
  PermissionPreview preview(@RequestBody Preview form, Authentication auth, HttpServletRequest req) {
    var actor = actors.subject(auth, req);
    String session = req.getSession(false).getId();
    if ("restore".equals(form.action()))
      return governance.restorePreview(actor, session, form.snapshot(), form.revision());
    PolicyChange change = switch (form.action() == null ? "" : form.action()) {
      case "account" -> new PolicyChange.AccountState(form.user(), form.operation(), form.reason());
      case "membership" -> new PolicyChange.Membership(form.user(), set(form.roles()), set(form.campuses()));
      case "role" -> new PolicyChange.RolePolicy(form.role(), form.label(), form.enabled(),
          set(form.parents()), set(form.mutexes()), form.grants() == null ? List.of() : form.grants().stream()
              .map(g -> new Grant(form.role(), Permission.from(g.permission()), g.scope(), g.reference())).toList());
      default -> throw new BusinessException(400, "请选择有效的权限配置操作。");
    };
    return governance.preview(actor, session, change, form.revision());
  }

  // 只接收确认凭据，实际变更参数保存在服务端的预演方案中。
  @PostMapping("/governance/commit")
  Map<String, Long> commit(@Valid @RequestBody Confirmation input, Authentication auth, HttpServletRequest req) {
    return Map.of("revision", governance.submit(actors.subject(auth, req), req.getSession(false).getId(), input.token()));
  }

  @PostMapping("/governance/snapshot")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String, Long> snapshot(@Valid @RequestBody Snapshot input, Authentication auth, HttpServletRequest req) {
    return Map.of("id", governance.snapshot(actors.subject(auth, req), input.role(), input.label()));
  }

  @GetMapping("/audit")
  Map<String, Object> audit(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "all") String result,
      @RequestParam(defaultValue = "1") int page, @RequestParam(required = false) Long id, Authentication auth, HttpServletRequest req) {
    return views.audit(actors.subject(auth, req), q, result, page, id);
  }

  @GetMapping("/operations")
  Map<String, Object> operations(@RequestParam(defaultValue = "all") String state,
      @RequestParam(defaultValue = "1") int page, @RequestParam(required = false) Long run, Authentication auth, HttpServletRequest req) {
    return operations.overview(actors.subject(auth, req), state, page, run);
  }

  @PostMapping("/operations")
  Map<String, Long> operate(@RequestBody Operation input, Authentication auth, HttpServletRequest req) {
    var actor = actors.subject(auth, req);
    switch (input.action() == null ? "" : input.action()) {
      case "check": return Map.of("run", checks.run(actor));
      case "maintain": runtime.runNow(actor); break;
      case "replay": notifications.replay(actor, input.event()); break;
      default: throw new BusinessException(400, "请选择有效的运行操作。");
    }
    return Map.of();
  }

  @GetMapping("/exports")
  Map<String, Object> exports(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) Long id,
      Authentication auth, HttpServletRequest req) {
    return jobViews.overview(actors.subject(auth, req), page, id);
  }

  @PostMapping("/exports")
  @ResponseStatus(HttpStatus.ACCEPTED)
  Map<String, Long> export(@RequestBody Export input, Authentication auth, HttpServletRequest req) {
    var selection = new ExportRequest(ReportKind.parse(input.kind()), input.side(), input.state(), input.result(), input.keyword());
    return Map.of("id", jobs.create(actors.subject(auth, req), selection, input.key()));
  }

  @PostMapping("/exports/{id}/cancel")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void cancel(@PathVariable long id, Authentication auth, HttpServletRequest req) {
    jobs.cancel(actors.subject(auth, req), id);
  }

  // 下载经任务服务重新校验访问范围，并为浏览器提供附件名称。
  @GetMapping("/exports/{id}/download")
  ResponseEntity<byte[]> download(@PathVariable long id, Authentication auth, HttpServletRequest req) {
    try (var artifact = jobs.download(actors.subject(auth, req), id)) {
      return ResponseEntity.ok().cacheControl(CacheControl.noStore())
          .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
          .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=campusloop-" + id + ".csv")
          .body(artifact.content());
    }
  }

  private static <T> Set<T> set(Set<T> values) { return values == null ? Set.of() : values; }

  record Student(@NotBlank @Size(max = 20) String number, @NotBlank @Size(max = 32) String name, @NotBlank String campus) {}
  record Staff(@NotBlank @Size(max = 24) String username, @NotBlank @Size(max = 20) String name, @NotBlank String kind,
               @NotBlank @Size(max = 72) String password) {}
  record Confirmation(@NotBlank @Size(max = 80) String token) {}
  record Snapshot(@NotBlank String role, @NotBlank String label) {}
  record Operation(String action, long event) {}
  record Export(String kind, String side, String state, String result, String keyword, String key) {}
  record GrantInput(String permission, String scope, String reference) {}
  record Preview(String action, long revision, long user, long snapshot, String operation, String reason, String role,
                 String label, boolean enabled, Set<String> roles, Set<String> campuses, Set<String> parents,
                 Set<String> mutexes, List<GrantInput> grants) {}
}
