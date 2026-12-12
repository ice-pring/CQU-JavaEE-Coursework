<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="个人中心"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <section class="workspace-hero">
      <span class="avatar profile-avatar ${actor.color}">${actor.initial}</span>
      <div class="workspace-intro">
        <p class="eyebrow">MY CAMPUSLOOP</p>
        <h1><c:out value="${actor.name}"/>的校园小站</h1>
        <p>${actor.campus}<span class="footer-dot">·</span><c:out value="${empty profile.bio ? '让喜欢的好物，继续流转。' : profile.bio}"/>
        </p>
        <c:if test="${actor.frozen}"><span class="tag pending">已暂停新增交易，可继续处理已有订单</span>
        </c:if>
      </div>
      <div class="profile-actions"><a class="button outlined" href="${base}/settings"><u:icon name="edit"/>编辑资料</a><a class="button text" href="${base}/addresses"><u:icon name="location_on"/>管理地址</a><a class="button text" href="${base}/hidden"><u:icon name="visibility"/>不感兴趣的商品</a>
      </div>
    </section>
    <div class="workspace-stats" aria-label="我的数据">
      <a class="stat-card" href="${base}/mine"><span class="stat-icon"><u:icon name="inventory_2"/></span><span class="stat-value">${dashboard.listings}</span><span>我的发布<small>${dashboard.available}件正在出售</small></span><u:icon name="chevron_right"/></a>
      <a class="stat-card" href="${base}/orders?status=ongoing"><span class="stat-icon"><u:icon name="handshake"/></span><span class="stat-value">${dashboard.ongoing}</span><span>进行中交易<small>跟进每一步交接</small></span><u:icon name="chevron_right"/></a>
      <a class="stat-card" href="${base}/favorites"><span class="stat-icon"><u:icon name="favorite"/></span><span class="stat-value">${dashboard.favorites}</span><span>我的收藏<small>留住心动的好物</small></span><u:icon name="chevron_right"/></a>
      <a class="stat-card" href="${base}/messages?unread=true"><span class="stat-icon"><u:icon name="notifications"/></span><span class="stat-value">${dashboard.unread}</span><span>未读通知<small>查看最新进展</small></span><u:icon name="chevron_right"/></a>
    </div>
    <div class="workspace-columns">
      <section class="panel todo-panel">
        <div class="panel-heading">
          <div>
            <p class="eyebrow">NEXT UP</p>
            <h2>接下来做什么</h2>
          </div><span class="tag neutral">交易与发布跟进</span>
        </div>
        <c:choose>
          <c:when test="${not empty dashboard.tasks}">
            <div class="todo-list">
              <c:forEach items="${dashboard.tasks}" var="task">
                <a class="todo-item ${task.waiting ? 'is-waiting' : ''}" href="${base}${task.path}"><span class="todo-icon"><u:icon name="${task.icon}"/></span><span><strong>${task.label}</strong><small><c:out value="${task.title}"/></small></span><span class="task-state">${task.statusLabel}</span><u:icon name="arrow_forward"/></a>
              </c:forEach>
            </div>
          </c:when>
          <c:otherwise>
            <div class="quiet-state"><span class="empty-icon"><u:icon name="task_alt"/></span>
              <h3>手头的交接都安排好了</h3>
              <p>有需要你处理的进展，会在这里提醒。</p><a class="button tonal" href="${base}/market">去发现下一件好物</a>
            </div>
          </c:otherwise>
        </c:choose>
      </section>
      <div class="workspace-side">
        <section class="panel share-prompt"><u:icon name="inventory_2"/>
          <h2>闲置，也有下一站。</h2>
          <p>一张清晰照片，一段真实说明，就能开始一次校园交接。</p>
          <c:choose>
            <c:when test="${canPublish}"><a class="button filled" href="${base}/publish">发布一件闲置<u:icon name="add"/></a>
            </c:when>
            <c:otherwise>
              <p class="muted">${actor.frozen ? '当前账号暂停新增交易，已有订单可继续处理。' : '当前账号暂时无法发布，请联系平台管理员。'}</p>
            </c:otherwise>
          </c:choose>
        </section>
        <section class="panel reputation-panel">
          <div class="panel-heading">
            <h2>我的交易足迹</h2><u:icon name="history"/>
          </div>
          <div class="footprint-number">${dashboard.completed}<small>笔已完成交易</small>
          </div>
          <p class="muted">
            <c:choose>
              <c:when test="${dashboard.rating.count gt 0}">收到${dashboard.rating.count}条买家评价，平均${dashboard.rating.average}分。</c:when>
              <c:otherwise>成交后的真实评价，会成为你分享好物的口碑。</c:otherwise>
            </c:choose>
          </p>
          <a class="button text compact" href="${base}/seller?id=${actor.id}">查看我的公开主页<u:icon name="arrow_outward"/></a>
        </section>
      </div>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
