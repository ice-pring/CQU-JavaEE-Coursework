package campusloop.web;

import campusloop.application.BusinessException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;

// 偏好写入与恢复均按会话身份受理，客户端只提交商品编号。
public final class InterestServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    request.setAttribute(
        "hiddenPage",
        Requests.app(request)
            .preferences()
            .page(Requests.subject(request), Requests.pageNumber(request)));
    Requests.page(request, response, "hidden", "account");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    String action = Requests.text(request, "action");
    if (!java.util.Set.of("hide", "restore").contains(action))
      throw new BusinessException(400, "请选择有效的商品偏好操作。");
    boolean hidden = "hide".equals(action);
    Requests.app(request)
        .preferences()
        .change(Requests.subject(request), Requests.number(request, "id"), hidden);
    if ("application/json".equals(request.getHeader("Accept"))) {
      response.setContentType("application/json;charset=UTF-8");
      response.getWriter().write(Json.encode(Map.of("hidden", hidden)));
    } else {
      Requests.flash(request, hidden ? "已设为不感兴趣" : "已恢复显示");
      Requests.redirect(request, response, "/hidden");
    }
  }
}
