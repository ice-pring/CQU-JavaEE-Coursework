package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.authorization.AccessDenied;
import campusloop.jobs.*;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Map;

// 页面、状态轮询与下载都从当前会话取得身份；后台任务使用自己的固定身份。
public final class ExportServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var subject = Requests.subject(request);
    var app = Requests.app(request);
    if ("/exports/download".equals(request.getServletPath())) {
      try (var download = app.jobs().download(subject, Requests.number(request, "id"))) {
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader(
            "Content-Disposition",
            "attachment; filename=\"CampusLoop-"
                + download.kind().name().toLowerCase(java.util.Locale.ROOT)
                + "-"
                + download.id()
                + ".csv\"");
        response.setHeader("X-Report-SHA256", download.sha256());
        response.setContentLength(download.content().length);
        response.getOutputStream().write(download.content());
      }
      return;
    }
    if ("/exports/status".equals(request.getServletPath())) {
      var job = app.jobs().get(subject, Requests.number(request, "id"));
      response.setContentType("application/json;charset=UTF-8");
      response
          .getWriter()
          .write(
              "{\"id\":"
                  + job.id()
                  + ",\"status\":\""
                  + job.status()
                  + "\",\"rows\":"
                  + job.rowsDone()
                  + ",\"total\":"
                  + job.totalRows()
                  + ",\"terminal\":"
                  + job.status().isTerminal()
                  + "}");
      return;
    }
    Long id = Requests.text(request, "id").isEmpty() ? null : Requests.number(request, "id");
    if (request.getAttribute("formError") == null) form(request);
    request.setAttribute(
        "exports", app.jobViews().overview(subject, Requests.pageNumber(request), id));
    request.setAttribute(
        "formValues",
        Map.of(
            "kind",
            value(request, "kind", "TRADES"),
            "side",
            value(request, "side", "all"),
            "state",
            value(request, "status", "all"),
            "result",
            value(request, "result", "all"),
            "q",
            Requests.text(request, "q")));
    Requests.page(request, response, "exports", "exports");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var subject = Requests.subject(request);
    String action = Requests.text(request, "action");
    if ("cancel".equals(action)) {
      long id = Requests.number(request, "id");
      Requests.app(request).jobs().cancel(subject, id);
      Requests.flash(request, "取消请求已受理，任务会在安全检查点结束");
      Requests.redirect(request, response, "/exports?id=" + id);
      return;
    }
    if (!"create".equals(action)) throw new BusinessException(400, "请选择有效的导出操作。");
    try {
      long id =
          Requests.app(request)
              .jobs()
              .create(subject, form(request), Requests.text(request, "requestKey"));
      Requests.flash(request, "导出已受理，可在这里查看实际进度");
      Requests.redirect(request, response, "/exports?id=" + id);
    } catch (BusinessException error) {
      if (error instanceof AccessDenied) throw error;
      response.setStatus(error.getStatus());
      request.setAttribute("formError", error.getMessage());
      doGet(request, response);
    }
  }

  private static String value(HttpServletRequest request, String name, String fallback) {
    String value = Requests.text(request, name);
    return value.isEmpty() ? fallback : value;
  }

  private static ExportRequest form(HttpServletRequest request) {
    return new ExportRequest(
        ReportKind.parse(value(request, "kind", "TRADES")),
        value(request, "side", "all"),
        value(request, "status", "all"),
        value(request, "result", "all"),
        Requests.text(request, "q"));
  }
}
