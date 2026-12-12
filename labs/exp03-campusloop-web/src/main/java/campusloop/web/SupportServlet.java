package campusloop.web;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

// 提供帮助页及业务通知的筛选、分页和已读操作，与私密聊天记录分别管理。
public final class SupportServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    if ("/messages".equals(request.getServletPath())) {
      String kind = Requests.text(request, "kind");
      if (kind.isEmpty()) kind = "all";
      String unread = Requests.text(request, "unread");
      if (!java.util.Set.of("", "true").contains(unread))
        throw new campusloop.application.BusinessException(400, "消息筛选条件无效。");
      var inbox =
          Requests.app(request)
              .members()
              .inbox(
                  Requests.subject(request),
                  kind,
                  "true".equals(unread),
                  Requests.pageNumber(request));
      request.setAttribute("inbox", inbox);
      request.setAttribute("messages", inbox.get("messages"));
      request.setAttribute("kind", kind);
      request.setAttribute("unreadOnly", "true".equals(unread));
      MessageCenterPage.sidebar(
          request,
          null,
          "all".equals(kind) && unread.isEmpty() && Requests.pageNumber(request) == 1
              ? inbox
              : null);
      Requests.page(request, response, "messages", "messages");
    } else Requests.page(request, response, "help", "help");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response) {
    if (!"/messages".equals(request.getServletPath()))
      throw new campusloop.application.BusinessException(405, "请从消息中心执行此操作。");
    long user = Requests.actor(request).id();
    String action = Requests.text(request, "action");
    if ("read".equals(action)) {
      Requests.app(request)
          .members()
          .readMessage(Requests.subject(request), Requests.number(request, "id"));
      Requests.flash(request, "消息已标记为已读");
    } else if (action.isEmpty() || "all".equals(action)) {
      Requests.app(request).members().readAll(Requests.subject(request));
      Requests.flash(request, "消息已全部标记为已读");
    } else throw new campusloop.application.BusinessException(400, "请选择有效的消息操作。");
    Requests.redirect(request, response, Requests.returnPath(request));
  }
}
