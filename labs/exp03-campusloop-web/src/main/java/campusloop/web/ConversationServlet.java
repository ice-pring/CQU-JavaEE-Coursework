package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.authorization.AccessDenied;
import campusloop.persistence.ConversationRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;

// 普通表单与增量更新共用应用服务，正文只在已授权会话中返回。
public final class ConversationServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var subject = Requests.subject(request);
    var app = Requests.app(request);
    int page = Requests.pageNumber(request);
    String query = Requests.text(request, "q");
    String unread = Requests.text(request, "unread");
    if (!Set.of("", "true", "false").contains(unread))
      throw new BusinessException(400, "咨询未读筛选无效。");
    boolean unreadOnly = "true".equals(unread);
    String view = Requests.text(request, "view");
    if (!Set.of("", "list").contains(view)) throw new BusinessException(400, "咨询视图无效。");
    if ("/conversations/updates".equals(request.getServletPath())) {
      long id = sequence(request, "id"), after = sequence(request, "after");
      json(response, app.conversations().updates(subject, id, after, page, query, unreadOnly));
      return;
    }
    Long selected = Requests.text(request, "id").isEmpty() ? null : Requests.number(request, "id");
    boolean sourceListing = !Requests.text(request, "listing").isEmpty(),
        sourceOrder = !Requests.text(request, "order").isEmpty();
    if (sourceListing && sourceOrder) throw new BusinessException(400, "请从一件商品或一笔订单进入咨询。");
    boolean drafting = false;
    if (sourceListing || sourceOrder) {
      var context =
          app.conversations()
              .context(
                  subject,
                  Requests.number(request, sourceOrder ? "order" : "listing"),
                  sourceOrder);
      long existing = ((Number) context.get("existing")).longValue();
      if (existing != 0) {
        Requests.redirect(request, response, "/conversations?id=" + existing);
        return;
      }
      request.setAttribute("draft", context);
      drafting = true;
    }
    var inbox = app.conversations().list(subject, page, query, unreadOnly);
    MessageCenterPage.sidebar(request, inbox, null);
    request.setAttribute("inbox", inbox);
    request.setAttribute("conversationQuery", query);
    request.setAttribute("conversationUnreadOnly", unreadOnly);
    if (!drafting && selected == null && !"list".equals(view)) {
      @SuppressWarnings("unchecked")
      var rows = (List<Map<String, Object>>) inbox.get("items");
      if (!rows.isEmpty()) selected = ((Number) rows.get(0).get("id")).longValue();
    }
    if (!drafting && selected != null)
      request.setAttribute(
          "conversation",
          app.conversations()
              .thread(
                  subject,
                  selected,
                  Requests.text(request, "before").isEmpty()
                      ? null
                      : Requests.number(request, "before")));
    Requests.page(request, response, "conversations", "conversations");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var subject = Requests.subject(request);
    var app = Requests.app(request);
    String action = Requests.text(request, "action");
    boolean wantsJson =
        request.getHeader("Accept") != null
            && request.getHeader("Accept").contains("application/json");
    try {
      long id;
      if ("delete".equals(action)) {
        int page = Requests.pageNumber(request);
        String query = Requests.text(request, "q");
        String unread = Requests.text(request, "unread");
        if (query.length() > 80 || !Set.of("", "true", "false").contains(unread))
          throw new BusinessException(400, "咨询筛选无效。");
        app.conversationService().delete(subject, selection(request));
        if (wantsJson) {
          json(response, app.conversations().updates(subject, 0, 0, page, query, "true".equals(unread)));
        } else {
          Requests.flash(request, "所选会话已删除");
          Requests.redirect(request, response, "/conversations?view=list");
        }
        return;
      } else if ("open".equals(action)) {
        String source = Requests.text(request, "source");
        if (!Set.of("listing", "order").contains(source))
          throw new BusinessException(400, "咨询来源无效。");
        var receipt =
            app.conversationService()
                .open(
                    subject,
                    Requests.number(request, "sourceId"),
                    "order".equals(source),
                    request.getParameter("body"),
                    Requests.text(request, "requestKey"));
        id = receipt.thread();
        if (wantsJson) {
          json(
              response,
              Map.of(
                  "thread",
                  id,
                  "sequence",
                  receipt.sequence(),
                  "nextKey",
                  UUID.randomUUID().toString()));
          return;
        }
      } else if ("send".equals(action)) {
        id = Requests.number(request, "id");
        var receipt =
            app.conversationService()
                .send(
                    subject,
                    id,
                    request.getParameter("body"),
                    Requests.text(request, "requestKey"));
        if (wantsJson) {
          json(
              response,
              Map.of(
                  "thread",
                  id,
                  "sequence",
                  receipt.sequence(),
                  "nextKey",
                  UUID.randomUUID().toString()));
          return;
        }
      } else if ("read".equals(action)) {
        id = Requests.number(request, "id");
        long through = app.conversationService().read(subject, id, sequence(request, "through"));
        if (wantsJson) {
          long chatUnread = app.conversations().unread(subject);
          json(
              response,
              Map.of(
                  "through",
                  through,
                  "unread",
                  chatUnread,
                  "globalUnread",
                  chatUnread + app.orders().unread(subject)));
          return;
        }
      } else throw new BusinessException(400, "请选择有效的咨询操作。");
      Requests.redirect(request, response, "/conversations?id=" + id);
    } catch (BusinessException error) {
      if (error instanceof AccessDenied) throw error;
      response.setStatus(error.getStatus());
      if (wantsJson) {
        json(response, Map.of("error", error.getMessage()));
        return;
      }
      if ("delete".equals(action)) throw error;
      request.setAttribute("conversationError", error.getMessage());
      request.setAttribute("messageBody", request.getParameter("body"));
      if ("open".equals(action)) {
        String source = Requests.text(request, "source");
        if (Set.of("listing", "order").contains(source)) {
          var context =
              app.conversations()
                  .context(subject, Requests.number(request, "sourceId"), "order".equals(source));
          long existing = ((Number) context.get("existing")).longValue();
          if (existing != 0)
            request.setAttribute(
                "conversation", app.conversations().thread(subject, existing, null));
          else request.setAttribute("draft", context);
        }
        request.setAttribute("inbox", app.conversations().list(subject, 1, "", false));
        request.setAttribute("conversationQuery", "");
        request.setAttribute("conversationUnreadOnly", false);
        Requests.page(request, response, "conversations", "conversations");
      } else doGet(request, response);
    }
  }

  private static Map<Long, Long> selection(HttpServletRequest request) {
    String[] selected = request.getParameterValues("selection");
    if (selected == null || selected.length > ConversationRepository.PAGE_SIZE)
      throw new BusinessException(400, "请选择本页要删除的会话。");
    Map<Long, Long> result = new HashMap<>();
    try {
      for (String row : selected) {
        String[] pair = row.split(":", 2);
        if (pair.length != 2) throw new NumberFormatException();
        long id = Long.parseLong(pair[0]), through = Long.parseLong(pair[1]);
        if (id < 1 || through < 1 || result.putIfAbsent(id, through) != null)
          throw new NumberFormatException();
      }
    } catch (NumberFormatException invalid) {
      throw new BusinessException(400, "会话选择无效，请重新勾选。");
    }
    return result;
  }

  private static long sequence(HttpServletRequest request, String name) {
    String text = Requests.text(request, name);
    if (text.isEmpty()) return 0;
    try {
      long value = Long.parseLong(text);
      if (value < 0) throw new NumberFormatException();
      return value;
    } catch (NumberFormatException invalid) {
      throw new BusinessException(400, "消息位置无效，请从页面重新进入。");
    }
  }

  private static void json(HttpServletResponse response, Map<String, ?> value) throws IOException {
    response.setContentType("application/json;charset=UTF-8");
    response.getWriter().write(Json.encode(value));
  }
}
