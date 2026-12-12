package campusloop.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

// 聊天与通知共用消息侧栏；通知预览只取当前账号最新的一条。
final class MessageCenterPage {
  private MessageCenterPage() {}

  static void sidebar(
      HttpServletRequest request,
      Map<String, Object> conversations,
      Map<String, Object> notifications) {
    var app = Requests.app(request);
    var subject = Requests.subject(request);
    if (conversations == null && Boolean.TRUE.equals(request.getAttribute("canChatRead")))
      conversations = app.conversations().list(subject, 1, "", false);
    request.setAttribute("conversationInbox", conversations);
    if (Boolean.TRUE.equals(request.getAttribute("canPersonal"))) {
      if (notifications == null) notifications = app.members().inbox(subject, "all", false, 1);
      var items = (List<?>) notifications.get("messages");
      request.setAttribute("notificationPreview", items.isEmpty() ? null : items.get(0));
    }
  }
}
