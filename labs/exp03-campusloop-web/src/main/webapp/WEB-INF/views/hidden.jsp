<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="不感兴趣的商品"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %></head>
  <body><%@ include file="partials/header.jspf" %>
    <a class="button text compact" href="${base}/account"><u:icon name="arrow_back"/>个人中心</a>
    <div data-hidden-view data-page="${hiddenPage.page}" class="hidden-preferences">
      <div class="page-heading"><div><h1>不感兴趣的商品</h1><p>管理你的浏览偏好，恢复后可以再次在集市中遇见。</p></div><span class="count-label">${hiddenPage.total}件商品</span></div>
      <c:choose>
        <c:when test="${not empty hiddenPage.items}"><div class="hidden-items">
          <c:forEach items="${hiddenPage.items}" var="item"><article class="hidden-entry"><span class="hidden-entry-icon"><u:icon name="inventory_2"/></span><div><h2><c:out value="${item.title}"/></h2><p>${item.time}设为不感兴趣</p></div><form action="${base}/interest" method="post" data-interest-form><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="restore"><input type="hidden" name="id" value="${item.id}"><button class="button outlined compact">恢复显示</button></form></article></c:forEach>
        </div></c:when>
        <c:otherwise><div class="empty-state"><div class="empty-icon"><u:icon name="visibility"/></div><h2>这里还没有商品</h2><p>在商品卡片的三点菜单中，可以管理浏览偏好。</p><a class="button filled" href="${base}/market">去集市逛逛</a></div></c:otherwise>
      </c:choose>
      <c:if test="${hiddenPage.pageCount gt 1}"><nav class="pagination" aria-label="偏好记录翻页"><c:forEach begin="1" end="${hiddenPage.pageCount}" var="p"><a class="chip ${p eq hiddenPage.page ? 'selected' : ''}" href="${base}/hidden?page=${p}">${p}</a></c:forEach></nav></c:if>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
