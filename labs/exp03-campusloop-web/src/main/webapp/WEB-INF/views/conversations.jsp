<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="消息"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %><link rel="stylesheet" href="${base}/assets/conversations.css?v=8">
  </head>
  <body class="conversation-page"><%@ include file="partials/header.jspf" %>
    <h1 class="sr-only">消息</h1>
    <c:if test="${not empty conversationError}">
      <div class="notice warning" role="alert"><u:icon name="info"/><span><c:out value="${conversationError}"/></span>
      </div>
    </c:if>
    <div class="conversation-layout ${not empty conversation or not empty draft ? 'has-selected' : ''}" data-message-center data-active-pane="chat" data-conversation-page data-base="${base}" data-thread="${empty conversation ? 0 : conversation.id}" data-after="${empty conversation ? 0 : conversation.through}" data-deleted-through="${empty conversation ? 0 : conversation.deletedThrough}" data-history="${not empty conversation and conversation.history}" data-query="<c:out value='${conversationQuery}'/>" data-page="${inbox.page}" data-unread="${conversationUnreadOnly}">
    <%@ include file="partials/conversation-sidebar.jspf" %>
    <section class="conversation-panel" aria-label="会话内容" data-chat-pane>
      <c:choose>
        <c:when test="${not empty draft}">
          <header class="conversation-peer"><a class="icon-button conversation-back" href="${base}/conversations?view=list" aria-label="返回咨询列表"><u:icon name="arrow_back"/></a><a class="avatar ${draft.peerColor}" href="${base}/seller?id=${draft.peerId}" aria-label="查看<c:out value='${draft.peerName}'/>的个人资料"><c:out value="${draft.peerInitial}"/></a>
            <div>
              <h2><a href="${base}/seller?id=${draft.peerId}"><c:out value="${draft.peerName}"/></a>
              </h2>
              <p>发送第一条留言，开始这次咨询</p>
            </div>
          </header>
          <div class="conversation-context"><img src="${base}/${draft.image}" alt="咨询商品封面">
            <div><strong><c:out value="${draft.title}"/></strong><span>¥${draft.price} · <c:out value="${draft.campus}"/></span><small>咨询开始时的商品信息 · 第${draft.version}版</small>
            </div>
          </div>
          <div class="conversation-welcome"><span class="conversation-welcome-icon"><u:icon name="forum"/></span>
            <h3>先聊聊这件好物</h3>
            <p>可以问问成色、使用情况，或约一个方便的交接时间。</p><span>首条留言发送后，会话与商品信息一同保存。</span>
          </div>
          <form class="conversation-composer" action="${base}/conversations" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="open"><input type="hidden" name="source" value="${draft.source}"><input type="hidden" name="sourceId" value="${draft.sourceId}"><input type="hidden" name="requestKey" value="${requestKey}">
            <label class="sr-only" for="chat-body">给对方的留言</label><textarea id="chat-body" name="body" maxlength="1000" rows="3" required placeholder="你好，我想了解一下这件好物……"><c:out value="${messageBody}"/></textarea>
            <div class="composer-bottom"><span>最多1000字</span><button class="button filled">发送留言<u:icon name="arrow_forward"/></button>
            </div>
          </form>
        </c:when>
        <c:when test="${not empty conversation}">
          <header class="conversation-peer"><a class="icon-button conversation-back" href="${base}/conversations?view=list" aria-label="返回咨询列表"><u:icon name="arrow_back"/></a><a class="avatar ${conversation.peerColor}" href="${base}/seller?id=${conversation.peerId}" aria-label="查看<c:out value='${conversation.peerName}'/>的个人资料"><c:out value="${conversation.peerInitial}"/></a>
            <div>
              <h2><a href="${base}/seller?id=${conversation.peerId}"><c:out value="${conversation.peerName}"/></a>
              </h2>
              <p>围绕这件商品的专属咨询</p>
            </div><span class="tag neutral">咨询#${conversation.id}</span>
          </header>
          <div class="conversation-context"><img src="${base}/${conversation.image}" alt="咨询开始时的商品封面">
            <div><strong><c:out value="${conversation.title}"/></strong><span>¥${conversation.price} · <c:out value="${conversation.campus}"/></span><small>咨询开始时的商品信息 · 第${conversation.contextVersion}版</small>
            </div>
            <div class="context-links">
              <c:if test="${conversation.listingVisible}"><a class="button text compact" href="${base}/listing?id=${conversation.listing}">当前商品<u:icon name="arrow_forward"/></a>
              </c:if>
              <c:if test="${conversation.orderId gt 0}"><a class="button text compact" href="${base}/orders?id=${conversation.orderId}">相关订单<u:icon name="shopping_bag"/></a>
              </c:if>
            </div>
          </div>
          <div class="conversation-history">
            <a data-chat-older href="${base}/conversations?id=${conversation.id}&amp;before=${conversation.first}" ${conversation.hasOlder ? '' : 'hidden'}>更早的消息</a>
            <c:if test="${conversation.history}"><span>正在查看历史记录</span><a href="${base}/conversations?id=${conversation.id}">返回最新</a>
            </c:if>
          </div>
          <p class="conversation-cleared" data-chat-cleared ${conversation.deletedThrough gt 0 and conversation.lastSequence eq conversation.deletedThrough and not conversation.history ? '' : 'hidden'}>聊天已清空，可以继续发送新消息。</p>
          <div class="conversation-timeline" data-chat-timeline role="log" aria-label="聊天记录" aria-live="polite" aria-relevant="additions" tabindex="0">
            <c:forEach items="${conversation.messages}" var="message">
              <article class="chat-message ${message.own ? 'own' : 'peer'}" data-sequence="${message.sequence}">
                <span class="chat-bubble"><c:out value="${message.body}"/></span>
                <div class="chat-message-meta"><time>${message.time}</time>
                  <c:if test="${message.own}"><span class="chat-read-state">${message.read ? '已读' : '已发送'}</span>
                  </c:if>
                </div>
              </article>
            </c:forEach>
          </div>
          <button class="chat-new-messages" type="button" data-chat-jump hidden>有新消息，回到最新<u:icon name="keyboard_arrow_down"/></button>
          <form class="conversation-read-fallback" action="${base}/conversations" method="post" data-chat-read><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="read"><input type="hidden" name="id" value="${conversation.id}"><input type="hidden" name="through" value="${conversation.through}"><button class="button text compact">已看完以上消息</button>
          </form>
          <c:choose>
            <c:when test="${conversation.history}">
              <div class="conversation-readonly">回到最新消息后继续沟通。<a href="${base}/conversations?id=${conversation.id}">返回最新</a>
              </div>
            </c:when>
            <c:when test="${conversation.canSend}">
              <form class="conversation-composer" action="${base}/conversations" method="post" data-chat-send><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="send"><input type="hidden" name="id" value="${conversation.id}"><input type="hidden" name="requestKey" value="${requestKey}">
                <label class="sr-only" for="chat-body">给对方的留言</label><textarea id="chat-body" name="body" maxlength="1000" rows="3" required placeholder="说说商品细节或交接安排……"><c:out value="${messageBody}"/></textarea>
                <p class="composer-error" data-chat-error role="alert" hidden>
                </p>
                <div class="composer-bottom"><span>Enter发送 · Shift+Enter换行</span><button class="button filled" data-chat-submit>发送<u:icon name="arrow_forward"/></button>
                </div>
              </form>
            </c:when>
            <c:otherwise>
              <div class="conversation-readonly"><c:out value="${conversation.sendReason}"/>
              </div>
            </c:otherwise>
          </c:choose>
        </c:when>
        <c:otherwise>
          <%@ include file="partials/conversation-empty.jspf" %>
        </c:otherwise>
      </c:choose>
    </section>
  </div>
  <c:if test="${not empty conversation}"><template data-chat-placeholder><%@ include file="partials/conversation-empty.jspf" %></template></c:if>
  <%@ include file="partials/footer.jspf" %>
  <script src="${base}/assets/message-center.js?v=3" defer></script>
  <script src="${base}/assets/conversation-list.js?v=2" defer></script>
  <script src="${base}/assets/conversations.js?v=7" defer></script>
</body>
</html>
