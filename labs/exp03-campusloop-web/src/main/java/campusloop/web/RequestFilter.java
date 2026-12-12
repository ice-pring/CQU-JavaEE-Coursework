package campusloop.web;

import campusloop.application.BusinessException;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

// 编码先于参数解析；身份每次从当前账户装载，POST统一校验会话CSRF凭据。
public final class RequestFilter implements Filter {
  @Override
  public void doFilter(ServletRequest input, ServletResponse output, FilterChain chain)
      throws IOException, ServletException {
    HttpServletRequest request = (HttpServletRequest) input;
    HttpServletResponse response = (HttpServletResponse) output;
    request.setCharacterEncoding("UTF-8");
    response.setCharacterEncoding("UTF-8");
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader("Referrer-Policy", "same-origin");
    response.setHeader(
        "Content-Security-Policy",
        "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline';"
            + " script-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'");
    String path =
        request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
    if (path.startsWith("/assets/") && !path.startsWith("/assets/images/")) {
      chain.doFilter(request, response);
      return;
    }
    response.setHeader("Cache-Control", "no-store");
    String trace = UUID.randomUUID().toString().substring(0, 8);
    request.setAttribute("traceId", trace);
    response.setHeader("X-Request-Id", trace);
    try {
      var session = request.getSession();
      if (session.getAttribute("csrf") == null)
        session.setAttribute("csrf", UUID.randomUUID().toString());
      request.setAttribute("csrf", session.getAttribute("csrf"));
      request.setAttribute("requestKey", UUID.randomUUID().toString());
      Object id = session.getAttribute("actorId");
      if (id instanceof Long userId) {
        var user = Requests.app(request).catalog().user(userId);
        if (!user.enabled()) {
          session.removeAttribute("actorId");
          throw new BusinessException(403, "当前账号已停用，请联系管理员。");
        }
        request.setAttribute("actor", user);
        request.setAttribute("staffWorkspace", !user.isStudent());
        request.setAttribute(
            "homePath",
            user.isStudent() ? "/market" : "ADMIN".equals(user.kind()) ? "/admin" : "/review");
        // 网页按当前账号分配自动生效；用户进入对应身份的界面即可操作。
        var subject =
            new campusloop.authorization.AccessSubject(userId, java.util.Set.of(), true, trace);
        request.setAttribute("subject", subject);
        // 页面据此显示操作入口，实际提交仍由服务层按目标和当前授权复核。
        var capabilities = Requests.app(request).access().capabilities(subject);
        request.setAttribute("capabilities", capabilities);
        request.setAttribute("canReview", capabilities.get("review:read"));
        request.setAttribute("canGovern", capabilities.get("iam:manage"));
        request.setAttribute("canAudit", capabilities.get("audit:read"));
        request.setAttribute("canSystem", capabilities.get("system:read"));
        request.setAttribute("canPersonal", capabilities.get("personal:manage"));
        request.setAttribute("canPublish", capabilities.get("listing:publish"));
        request.setAttribute("canChatRead", capabilities.get("chat:read"));
        request.setAttribute("canChatSend", capabilities.get("chat:send"));
        long notificationUnread = Requests.app(request).orders().unread(subject);
        request.setAttribute("unreadCount", notificationUnread);
        long conversationUnread = Requests.app(request).conversations().unread(subject);
        request.setAttribute("conversationUnread", conversationUnread);
        request.setAttribute("messageUnreadTotal", conversationUnread + notificationUnread);
        if (!user.isStudent()
            && java.util.Set.of(
                    "/market",
                    "/random-good",
                    "/interest",
                    "/hidden",
                    "/match",
                    "/favorites",
                    "/seller",
                    "/orders",
                    "/mine",
                    "/account",
                    "/settings",
                    "/publish",
                    "/edit",
                    "/favorite",
                    "/messages",
                    "/conversations",
                    "/conversations/updates",
                    "/addresses")
                .contains(path)) {
          if ("GET".equals(request.getMethod()) && (path.equals("/market") || path.equals("/"))) {
            Requests.redirect(request, response, request.getAttribute("homePath").toString());
            return;
          }
          throw new BusinessException(403, "当前为工作账号，请在工作台处理审核或管理事务。");
        }
      }
      boolean publicPage =
          java.util.Set.of("/login", "/staff-login", "/register", "/auth", "/help").contains(path);
      if (request.getAttribute("actor") == null && !publicPage)
        throw new BusinessException(401, "请使用校园账号登录后浏览。");
      request.setAttribute("campusOptions", Requests.app(request).admission().campuses());
      // 写请求在进入控制器前验证会话CSRF；上传异常在解析边界转换成明确的页面错误。
      if ("POST".equals(request.getMethod())) {
        if (request.getContentLengthLong() > 33_554_432)
          throw new BusinessException(413, "整次上传请控制在32MiB以内，单张商品照片最多5MiB。");
        String supplied;
        try {
          // 显式解析会保留容器的大小异常；仅取参数时，容器可能返回空CSRF掩盖超限原因。
          if (("/publish".equals(path) || "/edit".equals(path))
              && request.getContentType() != null
              && request
                  .getContentType()
                  .toLowerCase(java.util.Locale.ROOT)
                  .startsWith("multipart/")) request.getParts();
          supplied = request.getParameter("csrf");
        } catch (IllegalStateException error) {
          if (request.getContentType() != null && request.getContentType().startsWith("multipart/"))
            throw new BusinessException(413, "整次上传请控制在32MiB以内，单张商品照片最多5MiB。");
          throw error;
        } catch (ServletException malformed) {
          throw new BusinessException(400, "上传表单无法解析，请重新选择照片后提交。");
        }
        if (supplied == null
            || !MessageDigest.isEqual(
                supplied.getBytes(StandardCharsets.UTF_8),
                session.getAttribute("csrf").toString().getBytes(StandardCharsets.UTF_8)))
          throw new BusinessException(403, "页面的提交凭据已更新，请刷新后再试。");
      }
      request.setAttribute("flash", session.getAttribute("flash"));
      session.removeAttribute("flash");
      chain.doFilter(request, response);
    } catch (BusinessException error) {
      if (error instanceof campusloop.authorization.AccessDenied denied
          && request.getAttribute("subject")
              instanceof campusloop.authorization.AccessSubject subject) {
        try {
          // 业务事务拒绝后单独写审计，让拒绝原因能留在运行记录里。
          Requests.app(request).access().denied(subject, denied);
        } catch (RuntimeException auditError) {
          request.getServletContext().log("拒绝审计写入失败 [" + trace + "]", auditError);
        }
      }
      if (error.getStatus() == 401 && "GET".equals(request.getMethod())) {
        String next =
            path + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
        Requests.redirect(
            request,
            response,
            "/login?returnTo=" + java.net.URLEncoder.encode(next, StandardCharsets.UTF_8));
        return;
      }
      if (AuthServlet.replyError(
          request, response, error.getStatus(), error.getMessage(), error.getField())) return;
      response.setStatus(error.getStatus());
      request.setAttribute("errorMessage", error.getMessage());
      request.setAttribute("errorStatus", error.getStatus());
      Requests.page(request, response, "error", "");
    } catch (RuntimeException error) {
      request.getServletContext().log("请求失败 [" + trace + "]", error);
      boolean busy =
          error instanceof campusloop.persistence.TransactionFailure failure && failure.retryable();
      response.setStatus(busy ? 503 : 500);
      if (busy) response.setHeader("Retry-After", "2");
      request.setAttribute("errorStatus", busy ? 503 : 500);
      request.setAttribute(
          "errorMessage",
          busy
              ? "当前处理较多，请稍后重试；提交时保留原凭据。"
              : error instanceof campusloop.persistence.TransactionFailure failure
                      && failure.outcome()
                          == campusloop.persistence.TransactionFailure.Outcome.UNKNOWN
                  ? "本次操作的结果需要核验，请查看最新订单或审计记录；重试时保留原提交凭据。"
                  : "这一步暂时遇到了问题，请稍后再试。");
      if (AuthServlet.replyError(
          request, response, busy ? 503 : 500, request.getAttribute("errorMessage").toString(), ""))
        return;
      Requests.page(request, response, "error", "");
    }
  }
}
