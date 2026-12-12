package campusloop.web;

import campusloop.application.AppContext;
import campusloop.application.BusinessException;
import campusloop.domain.UserAccount;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

// 统一取得请求身份、校验参数及执行PRG跳转，使控制器使用一致的页面错误语义。
public final class Requests {
  private Requests() {}

  public static AppContext app(HttpServletRequest request) {
    return (AppContext) request.getServletContext().getAttribute("app");
  }

  public static UserAccount actor(HttpServletRequest request) {
    if (request.getAttribute("actor") instanceof UserAccount user) return user;
    throw new BusinessException(401, "登录后就能继续这一步。");
  }

  public static String text(HttpServletRequest request, String name) {
    String value = request.getParameter(name);
    return value == null ? "" : value.trim();
  }

  public static campusloop.authorization.AccessSubject subject(HttpServletRequest request) {
    actor(request);
    return (campusloop.authorization.AccessSubject) request.getAttribute("subject");
  }

  public static long number(HttpServletRequest request, String name) {
    try {
      long number = Long.parseLong(text(request, name));
      if (number < 1) throw new NumberFormatException();
      return number;
    } catch (NumberFormatException error) {
      throw new BusinessException(400, "请求中的编号无效，请从页面入口重新进入。");
    }
  }

  public static int version(HttpServletRequest request, String name) {
    long value = number(request, name);
    if (value > Integer.MAX_VALUE) throw new BusinessException(400, "页面版本无效，请刷新后继续。");
    return (int) value;
  }

  public static int pageNumber(HttpServletRequest request) {
    if (text(request, "page").isEmpty()) return 1;
    long value = number(request, "page");
    if (value > 100_000) throw new BusinessException(400, "页码超出范围，请从列表重新进入。");
    return (int) value;
  }

  public static void page(
      HttpServletRequest request, HttpServletResponse response, String view, String active)
      throws ServletException, IOException {
    request.setAttribute("active", active);
    request.getRequestDispatcher("/WEB-INF/views/" + view + ".jsp").forward(request, response);
  }

  public static void redirect(
      HttpServletRequest request, HttpServletResponse response, String path) {
    response.setStatus(HttpServletResponse.SC_SEE_OTHER);
    response.setHeader("Location", request.getContextPath() + path);
  }

  public static String returnPath(HttpServletRequest request) {
    String value = text(request, "returnTo");
    return value.startsWith("/")
            && !value.startsWith("//")
            && !value.contains("\\")
            && !value.contains("\r")
            && !value.contains("\n")
        ? value
        : "/market";
  }

  public static void flash(HttpServletRequest request, String text) {
    request.getSession().setAttribute("flash", text);
  }
}
