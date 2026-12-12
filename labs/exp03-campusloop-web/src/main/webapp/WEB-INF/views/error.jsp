<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="${errorStatus eq 409 ? '信息刚刚更新' : errorStatus eq 404 ? '暂时找不到' : errorStatus eq 403 ? '当前操作受限' : '这一步需要处理'}"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="empty-state">
      <div class="empty-icon"><u:icon name="${errorStatus eq 409 ? 'refresh' : errorStatus eq 404 ? 'search' : 'info'}"/>
      </div>
      <p class="eyebrow">${errorStatus}</p>
      <h1><c:out value="${pageTitle}"/>
      </h1>
      <p><c:out value="${errorMessage}"/>
      </p>
      <div><a class="button outlined" href="${base}/market" data-back>返回上一页</a> <a class="button filled" href="${base}${errorStatus eq 401 ? '/login' : '/market'}">${errorStatus eq 401 ? '去登录' : '去集市看看'}<u:icon name="arrow_forward"/></a>
      </div>
      <p class="mono">请求编号 ${traceId}</p>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
