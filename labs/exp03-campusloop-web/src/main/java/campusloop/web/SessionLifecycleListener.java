package campusloop.web;

import campusloop.application.AppContext;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionIdListener;
import jakarta.servlet.http.HttpSessionListener;

// 退出、会话到期或会话标识轮换时，释放绑定该会话的临时预演。
public final class SessionLifecycleListener implements HttpSessionListener, HttpSessionIdListener {
  @Override
  public void sessionDestroyed(HttpSessionEvent event) {
    clear(event, event.getSession().getId());
  }

  @Override
  public void sessionIdChanged(HttpSessionEvent event, String oldSessionId) {
    clear(event, oldSessionId);
  }

  private static void clear(HttpSessionEvent event, String id) {
    if (event.getSession().getServletContext().getAttribute("app") instanceof AppContext app)
      app.governance().discardSession(id);
  }
}
