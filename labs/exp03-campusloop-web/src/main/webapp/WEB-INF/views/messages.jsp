<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="通知"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %><link rel="stylesheet" href="${base}/assets/conversations.css?v=8"></head>
  <body class="conversation-page"><%@ include file="partials/header.jspf" %>
    <h1 class="sr-only">消息</h1>
    <div class="conversation-layout has-selected is-notifications" data-message-center data-active-pane="notifications" data-base="${base}" data-page="${conversationInbox.page}">
      <%@ include file="partials/conversation-sidebar.jspf" %>
      <%@ include file="partials/notification-panel.jspf" %>
    </div>
    <%@ include file="partials/footer.jspf" %>
    <script src="${base}/assets/message-center.js?v=3" defer></script>
    <script src="${base}/assets/conversation-list.js?v=2" defer></script>
  </body>
</html>
