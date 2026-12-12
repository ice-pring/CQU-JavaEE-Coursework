package campusloop.web;

import campusloop.application.BusinessException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

// 查询、检查、维护和重放分别交给具有当前授权边界的应用服务。
public final class OperationsServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    String state = Requests.text(request, "state");
    if (state.isEmpty()) state = "all";
    Long run = Requests.text(request, "run").isEmpty() ? null : Requests.number(request, "run");
    request.setAttribute(
        "operations",
        Requests.app(request)
            .operations()
            .overview(Requests.subject(request), state, Requests.pageNumber(request), run));
    request.setAttribute("projectionState", state);
    Requests.page(request, response, "operations", "operations");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response) {
    var app = Requests.app(request);
    var subject = Requests.subject(request);
    String destination = "/operations";
    switch (Requests.text(request, "action")) {
      case "check" -> {
        long run = app.checks().run(subject);
        destination += "?run=" + run + "#checks";
        Requests.flash(request, "一致性检查已完成，逐项结果已保存");
      }
      case "maintain" -> {
        app.runtime().runNow(subject);
        Requests.flash(request, "已执行一次运行维护，可查看最新处理结果");
      }
      case "replay" -> {
        app.notifications().replay(subject, Requests.number(request, "event"));
        Requests.flash(request, "通知事件已重放，收件记录沿用原事件身份");
      }
      default -> throw new BusinessException(400, "请选择有效的运行操作。");
    }
    Requests.redirect(request, response, destination);
  }
}
