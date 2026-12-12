<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="${oversight ? '交易查阅' : '我的交易'}"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / MY TRADES</p>
        <h1>${oversight ? '查阅授权范围内的交易。' : '好物交接，进度在这里。'}</h1>
        <p>共${orderPage.total}笔符合当前条件的交易。查看商品快照与过程记录，跟进每一步交接。</p>
      </div>
      <div class="heading-actions">
        <c:if test="${capabilities['report:manage'] and capabilities['report:export']}"><c:url var="tradeExportUrl" value="/exports"><c:param name="kind" value="TRADES"/><c:param name="side" value="${not oversight and side eq 'all' ? 'personal' : side}"/><c:param name="status" value="${status}"/><c:param name="q" value="${orderKeyword}"/></c:url><a class="button tonal" href="<c:out value='${tradeExportUrl}'/>">导出交易<u:icon name="download"/></a>
        </c:if><a class="button outlined" href="${base}/market">去集市看看<u:icon name="arrow_outward"/></a>
      </div>
    </div>
    <c:url var="allOrders" value="${orderPath}"><c:param name="side" value="all"/><c:param name="status" value="${status}"/><c:param name="q" value="${orderKeyword}"/></c:url>
    <c:url var="buyingOrders" value="${orderPath}"><c:param name="side" value="buying"/><c:param name="status" value="${status}"/><c:param name="q" value="${orderKeyword}"/></c:url>
    <c:url var="sellingOrders" value="${orderPath}"><c:param name="side" value="selling"/><c:param name="status" value="${status}"/><c:param name="q" value="${orderKeyword}"/></c:url>
    <nav class="tabs" aria-label="订单视角"><a class="tab ${side eq 'all' ? 'active' : ''}" href="<c:out value='${allOrders}'/>">全部交易</a><a class="tab ${side eq 'buying' ? 'active' : ''}" href="<c:out value='${buyingOrders}'/>">我买入的</a><a class="tab ${side eq 'selling' ? 'active' : ''}" href="<c:out value='${sellingOrders}'/>">我卖出的</a>
    </nav>
    <form class="list-toolbar" action="${base}${orderPath}" method="get"><input type="hidden" name="side" value="${side}">
      <label class="toolbar-select"><span>交易阶段</span>
        <select aria-label="交易阶段" name="status" data-auto-submit>
          <option value="all" ${status eq 'all' ? 'selected' : ''}>全部阶段</option>
          <option value="ongoing" ${status eq 'ongoing' ? 'selected' : ''}>进行中</option>
          <option value="REQUESTED" ${status eq 'REQUESTED' ? 'selected' : ''}>待接单</option>
          <option value="WAITING_HANDOVER" ${status eq 'WAITING_HANDOVER' ? 'selected' : ''}>待交付</option>
          <option value="WAITING_CONFIRMATION" ${status eq 'WAITING_CONFIRMATION' ? 'selected' : ''}>待确认</option>
          <option value="COMPLETED" ${status eq 'COMPLETED' ? 'selected' : ''}>已完成</option>
          <option value="CANCELLED" ${status eq 'CANCELLED' ? 'selected' : ''}>已取消</option>
          <option value="EXPIRED" ${status eq 'EXPIRED' ? 'selected' : ''}>超时关闭</option>
        </select>
      </label>
      <label class="toolbar-search"><u:icon name="search"/><input name="q" aria-label="搜索我的订单" maxlength="80" placeholder="按成交商品名称搜索" value="<c:out value='${orderKeyword}'/>">
      </label><button class="button tonal compact">筛选</button><span class="muted toolbar-count">共${orderPage.total}笔交易<c:if test="${oversight}"> · 完成交易额¥${orderPage.completedAmount}</c:if></span>
    </form>
    <c:choose>
      <c:when test="${not empty orders}">
        <div class="order-list">
          <c:forEach items="${orders}" var="order">
            <article class="order-list-card">
              <div class="order-list-top"><span class="mono">${order.number}<span class="footer-dot">·</span>${order.createdLabel}</span><span class="tag ${order.status.step eq 3 ? 'success' : order.status.step lt 0 ? 'neutral' : 'pending'}">${order.statusLabel}</span>
              </div>
              <div class="order-product"><a href="${base}/orders?id=${order.id}" tabindex="-1" aria-hidden="true"><img src="${base}/${order.image}" alt=""></a>
                <div>
                  <h3><a href="${base}/orders?id=${order.id}"><c:out value="${order.title}"/></a>
                  </h3>
                  <p>${order.buyerId eq actor.id ? '我买入的' : order.sellerId eq actor.id ? '我卖出的' : '授权查阅'}<span class="footer-dot">·</span>${order.campus} · <c:out value="${order.pickup}"/>
                  </p><span class="price"><small>¥</small>${order.price}</span>
                </div><a class="button tonal compact" href="${base}/orders?id=${order.id}">查看订单<u:icon name="arrow_forward"/></a>
              </div>
            </article>
          </c:forEach>
        </div>
      </c:when>
      <c:otherwise>
        <div class="empty-state">
          <div class="empty-icon"><u:icon name="shopping_bag"/>
          </div>
          <h2>这里还没有符合条件的交易</h2>
          <p>可以调整筛选，也可以回集市发现下一件好物。</p><a class="button tonal" href="${base}/orders">查看全部交易</a>
        </div>
      </c:otherwise>
    </c:choose>
    <c:if test="${orderPage.pages gt 1}">
      <nav class="pagination" aria-label="交易列表分页">
        <c:if test="${orderPage.page gt 1}"><c:url var="previous" value="${orderPath}"><c:param name="side" value="${side}"/><c:param name="status" value="${status}"/><c:param name="q" value="${orderKeyword}"/><c:param name="page" value="${orderPage.page - 1}"/></c:url><a class="button outlined compact" href="<c:out value='${previous}'/>">上一页</a>
        </c:if><span>第${orderPage.page} / ${orderPage.pages}页</span>
        <c:if test="${orderPage.page lt orderPage.pages}"><c:url var="next" value="${orderPath}"><c:param name="side" value="${side}"/><c:param name="status" value="${status}"/><c:param name="q" value="${orderKeyword}"/><c:param name="page" value="${orderPage.page + 1}"/></c:url><a class="button outlined compact" href="<c:out value='${next}'/>">下一页</a>
        </c:if>
      </nav>
    </c:if>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
