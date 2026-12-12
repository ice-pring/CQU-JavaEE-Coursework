package campusloop.web;

import campusloop.authorization.*;
import campusloop.persistence.Sql;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Map;

// 管理总览承载校园准入与工作账号开通，日常审核在独立队列中处理。
public final class AdminServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var app = Requests.app(request);
    var subject = Requests.subject(request);
    app.access().require(subject, Permission.IAM, AccessTarget.system());
    var accounts = app.admission();
    request.setAttribute("roster", accounts.roster(subject));
    request.setAttribute(
        "overview",
        app.database()
            .snapshot(
                c -> {
                  try (var s =
                          Sql.prepare(
                              c,
                              "SELECT (SELECT COUNT(*) FROM app_user WHERE account_kind='MEMBER'"
                                  + " AND enabled=TRUE),(SELECT COUNT(*) FROM listing WHERE"
                                  + " status='PENDING_REVIEW'),(SELECT COUNT(*) FROM trade_order"
                                  + " WHERE status IN"
                                  + " ('REQUESTED','WAITING_HANDOVER','WAITING_CONFIRMATION')),(SELECT"
                                  + " COUNT(*) FROM auth_audit)");
                      var r = s.executeQuery()) {
                    r.next();
                    return Map.of(
                        "students",
                        r.getLong(1),
                        "pending",
                        r.getLong(2),
                        "orders",
                        r.getLong(3),
                        "audits",
                        r.getLong(4));
                  }
                }));
    request.setAttribute("issuedCredential", request.getSession().getAttribute("issuedCredential"));
    request.getSession().removeAttribute("issuedCredential");
    Requests.page(request, response, "admin", "admin");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response) {
    var app = Requests.app(request);
    var accounts = app.admission();
    if ("roster".equals(Requests.text(request, "action"))) {
      String credential =
          accounts.addStudent(
              Requests.subject(request),
              Requests.text(request, "studentNo"),
              Requests.text(request, "name"),
              Requests.text(request, "campus"));
      request
          .getSession()
          .setAttribute("issuedCredential", Requests.text(request, "studentNo") + "：" + credential);
      Requests.flash(request, "学生已录入，请保存本次显示的激活凭据");
    } else if ("staff".equals(Requests.text(request, "action"))) {
      accounts.addStaff(
          Requests.subject(request),
          Requests.text(request, "username"),
          Requests.text(request, "name"),
          Requests.text(request, "kind"),
          request.getParameter("password"));
      Requests.flash(request, "专用工作账号已开通");
    } else throw new campusloop.application.BusinessException(400, "管理操作无效。");
    Requests.redirect(request, response, "/admin");
  }
}
