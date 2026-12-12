package campusloop.web;

import campusloop.application.BusinessException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Map;

// 学生通过在籍名单激活；工作身份由管理员开通，登录后进入各自首页。
public final class AuthServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    request.setAttribute("register", "/register".equals(request.getServletPath()));
    request.setAttribute("staffLogin", "/staff-login".equals(request.getServletPath()));
    Requests.page(request, response, "login", "");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    String action = Requests.text(request, "action");
    if ("logout".equals(action)) {
      request.getSession().invalidate();
      Requests.redirect(request, response, "/login");
      return;
    }
    boolean staff = "staff".equals(Requests.text(request, "portal"));
    var app = Requests.app(request);
    var accounts = app.admission();
    try {
      long id;
      if ("demo".equals(action)) {
        if (!app.demo()) throw new BusinessException(403, "演示快捷登录只在演示空间开放。");
        String username = Requests.text(request, "username");
        var demos =
            Map.of(
                "suqing",
                "20240001",
                "linran",
                "20240002",
                "zhouan",
                "20240003",
                "review",
                "review",
                "admin",
                "admin");
        if (!demos.containsKey(username)) throw new BusinessException(400, "请选择演示账号。");
        staff = username.equals("review") || username.equals("admin");
        id = accounts.login(demos.get(username), "Demo123!", staff);
      } else if ("register".equals(action)) {
        id =
            accounts.activate(
                Requests.text(request, "username"),
                Requests.text(request, "credential"),
                Requests.text(request, "name"),
                request.getParameter("password"));
      } else if ("login".equals(action)) {
        id =
            accounts.login(
                Requests.text(request, "username"), request.getParameter("password"), staff);
      } else throw new BusinessException(400, "登录操作无效。");
      var user = app.catalog().user(id);
      request.changeSessionId();
      request.getSession().setAttribute("actorId", id);
      request.getSession().setAttribute("csrf", java.util.UUID.randomUUID().toString());
      String message = "欢迎回来，" + user.name();
      Requests.flash(request, message);
      String destination =
          user.isStudent()
              ? Requests.returnPath(request)
              : "ADMIN".equals(user.kind()) ? "/admin" : "/review";
      if (jsonRequest(request)) {
        response.setContentType("application/json;charset=UTF-8");
        response
            .getWriter()
            .write(
                Json.encode(
                    Map.of(
                        "redirect", request.getContextPath() + destination, "message", message)));
      } else Requests.redirect(request, response, destination);
    } catch (BusinessException error) {
      if (replyError(request, response, error.getStatus(), error.getMessage(), error.getField()))
        return;
      response.setStatus(error.getStatus());
      request.setAttribute("formError", error.getMessage());
      request.setAttribute("formErrorField", error.getField());
      request.setAttribute("register", "register".equals(action));
      request.setAttribute("staffLogin", staff);
      Requests.page(request, response, "login", "");
    }
  }

  private static boolean jsonRequest(HttpServletRequest request) {
    return "/auth".equals(request.getServletPath())
        && "POST".equals(request.getMethod())
        && "application/json".equals(request.getHeader("Accept"));
  }

  // CSRF与业务错误共用响应形态，过期页面可更新凭据后由本人重新提交。
  static boolean replyError(
      HttpServletRequest request,
      HttpServletResponse response,
      int status,
      String message,
      String field)
      throws IOException {
    if (!jsonRequest(request)) return false;
    response.setStatus(status);
    response.setContentType("application/json;charset=UTF-8");
    response
        .getWriter()
        .write(
            Json.encode(
                Map.of(
                    "message",
                    message,
                    "field",
                    field,
                    "csrf",
                    request.getSession().getAttribute("csrf").toString())));
    return true;
  }
}
