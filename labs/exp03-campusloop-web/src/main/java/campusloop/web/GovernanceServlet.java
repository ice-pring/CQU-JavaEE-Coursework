package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.authorization.*;
import campusloop.persistence.GovernanceRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

// 角色、成员、快照和账户状态均进入同一预演—复核—提交流程。
public final class GovernanceServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var subject = Requests.subject(request);
    var app = Requests.app(request);
    var views = new GovernanceRepository(app.database());
    request.setAttribute("permissionOptions", Permission.values());
    switch (request.getServletPath()) {
      case "/access" -> {
        app.access().require(subject, Permission.IAM, AccessTarget.system());
        request.setAttribute("access", views.mine(subject, Requests.text(request, "permission")));
        Requests.page(request, response, "access", "governance");
      }
      case "/audit" -> {
        String result = Requests.text(request, "result");
        if (result.isEmpty()) result = "all";
        Long id = Requests.text(request, "id").isEmpty() ? null : Requests.number(request, "id");
        request.setAttribute(
            "audit",
            views.audit(
                subject, Requests.text(request, "q"), result, Requests.pageNumber(request), id));
        request.setAttribute("auditResult", result);
        request.setAttribute("auditQuery", Requests.text(request, "q"));
        request.setAttribute("auditDetail", id != null);
        Requests.page(request, response, "audit", "audit");
      }
      case "/policy-preview" -> {
        app.access().require(subject, Permission.IAM, AccessTarget.system());
        var preview =
            app.governance()
                .get(subject, request.getSession().getId(), Requests.text(request, "token"));
        request.setAttribute("preview", preview);
        long revision =
            app.database().snapshot(c -> PolicyState.actor(c, subject.userId()).revision());
        request.setAttribute(
            "previewStale", !preview.isCommitted() && preview.getRevision() != revision);
        Requests.page(request, response, "policy-preview", "governance");
      }
      default -> {
        long user = Requests.text(request, "user").isEmpty() ? 0 : Requests.number(request, "user");
        var view =
            views.overview(
                subject, Requests.text(request, "role"), user, Requests.pageNumber(request));
        request.setAttribute("governance", view);
        roleForm(request, view, false);
        Requests.page(request, response, "governance", "governance");
      }
    }
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var subject = Requests.subject(request);
    var app = Requests.app(request);
    String action = Requests.text(request, "action");
    app.access().require(subject, Permission.IAM, AccessTarget.system());
    if ("/access".equals(request.getServletPath()))
      throw new BusinessException(405, "权限诊断提供当前授权的只读说明，账号配置请到管理工作台处理。");
    if ("commit".equals(action)) {
      long revision =
          app.governance()
              .submit(subject, request.getSession().getId(), Requests.text(request, "token"));
      Requests.flash(request, "变更已提交，策略更新为v" + revision);
      Requests.redirect(
          request,
          response,
          app.access().capabilities(subject).get("iam:manage") ? "/governance" : "/login");
      return;
    }
    if ("snapshot".equals(action)) {
      app.governance()
          .snapshot(subject, Requests.text(request, "role"), Requests.text(request, "label"));
      Requests.flash(request, "角色快照已保存，可在恢复前重新预演");
      Requests.redirect(
          request,
          response,
          "/governance?role="
              + java.net.URLEncoder.encode(
                  Requests.text(request, "role"), java.nio.charset.StandardCharsets.UTF_8));
      return;
    }
    long revision = Requests.number(request, "revision");
    PermissionPreview preview;
    try {
      if ("restore".equals(action))
        preview =
            app.governance()
                .restorePreview(
                    subject,
                    request.getSession().getId(),
                    Requests.number(request, "snapshot"),
                    revision);
      else {
        PolicyChange change =
            switch (action) {
              case "role" -> role(request);
              case "membership" ->
                  new PolicyChange.Membership(
                      Requests.number(request, "user"),
                      values(request, "roleCode"),
                      values(request, "managedCampus"));
              case "account" ->
                  new PolicyChange.AccountState(
                      Requests.number(request, "user"),
                      Requests.text(request, "operation"),
                      Requests.text(request, "reason"));
              default -> throw new BusinessException(400, "请选择有效的治理操作。");
            };
        preview = app.governance().preview(subject, request.getSession().getId(), change, revision);
      }
      Requests.redirect(request, response, "/policy-preview?token=" + preview.getToken());
    } catch (BusinessException error) {
      if (error instanceof AccessDenied) throw error;
      response.setStatus(error.getStatus());
      request.setAttribute("formError", error.getMessage());
      // 保留表单参数供角色和成员表单回显，策略版本继续以最新页面为准。
      long user = Requests.text(request, "user").isEmpty() ? 0 : Requests.number(request, "user");
      String role = "role".equals(action) ? Requests.text(request, "role") : "";
      String submittedRole = role;
      if ("role".equals(action)
          && !app.database().snapshot(c -> PolicyState.load(c).roles().containsKey(submittedRole)))
        role = "new";
      var view = new GovernanceRepository(app.database()).overview(subject, role, user, 1);
      if ("membership".equals(action)) {
        view.put("userRoles", values(request, "roleCode"));
        view.put("userCampuses", values(request, "managedCampus"));
      }
      request.setAttribute("governance", view);
      roleForm(request, view, "role".equals(action));
      request.setAttribute("submittedAction", action);
      Requests.page(request, response, "governance", "governance");
    }
  }

  private static PolicyChange.RolePolicy role(HttpServletRequest request) {
    String role = Requests.text(request, "role");
    String[] permissions = request.getParameterValues("grantPermission"),
        scopes = request.getParameterValues("grantScope"),
        references = request.getParameterValues("grantReference");
    List<Grant> grants = new ArrayList<>();
    if (permissions != null) {
      if (scopes == null
          || references == null
          || scopes.length != permissions.length
          || references.length != permissions.length)
        throw new BusinessException(422, "授权行不完整，请检查后重新预演。");
      for (int index = 0; index < permissions.length; index++)
        if (!permissions[index].isBlank())
          grants.add(
              new Grant(
                  role, Permission.from(permissions[index]), scopes[index], references[index]));
    }
    return new PolicyChange.RolePolicy(
        role,
        Requests.text(request, "label"),
        "true".equals(Requests.text(request, "enabled")),
        values(request, "parent"),
        values(request, "mutex"),
        grants);
  }

  private static Set<String> values(HttpServletRequest request, String name) {
    String[] values = request.getParameterValues(name);
    return values == null ? Set.of() : Set.copyOf(Arrays.asList(values));
  }

  private static void roleForm(
      HttpServletRequest request, java.util.Map<String, Object> view, boolean submitted) {
    var role = (PolicyState.Role) view.get("selectedRole");
    List<java.util.Map<String, String>> grants = new ArrayList<>();
    if (submitted) {
      String[] permissions = request.getParameterValues("grantPermission"),
          scopes = request.getParameterValues("grantScope"),
          references = request.getParameterValues("grantReference");
      if (permissions != null)
        for (int index = 0; index < permissions.length; index++)
          grants.add(
              java.util.Map.of(
                  "permissionCode",
                  permissions[index],
                  "scope",
                  scopes != null && index < scopes.length ? scopes[index] : "OWN",
                  "reference",
                  references != null && index < references.length ? references[index] : ""));
    } else if (view.get("grants") instanceof List<?> values)
      for (Object value : values)
        if (value instanceof Grant grant)
          grants.add(
              java.util.Map.of(
                  "permissionCode",
                  grant.permission().code(),
                  "scope",
                  grant.scope(),
                  "reference",
                  grant.reference()));
    if (grants.isEmpty())
      grants.add(java.util.Map.of("permissionCode", "", "scope", "OWN", "reference", ""));
    request.setAttribute(
        "roleForm",
        java.util.Map.of(
            "code",
            submitted ? Requests.text(request, "role") : role.code(),
            "label",
            submitted ? Requests.text(request, "label") : role.label(),
            "enabled",
            submitted ? "true".equals(Requests.text(request, "enabled")) : role.enabled(),
            "parents",
            submitted ? values(request, "parent") : view.get("parents"),
            "mutexes",
            submitted ? values(request, "mutex") : view.get("mutexes"),
            "grants",
            grants));
  }
}
