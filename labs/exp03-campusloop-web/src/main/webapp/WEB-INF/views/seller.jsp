<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="${seller.name}的主页"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <nav class="breadcrumb" aria-label="当前位置"><a href="${base}/market">闲置集市</a><u:icon name="chevron_right"/><span>卖家主页</span>
    </nav>
    <section class="panel seller-page-heading"><span class="avatar avatar-lg ${seller.color}">${seller.initial}</span>
      <div>
        <p class="eyebrow">好物分享者</p>
        <h1><c:out value="${seller.name}"/>
        </h1>
        <p class="muted">${seller.campus}<span class="footer-dot">·</span>已完成${completedSales}笔卖出交易</p>
        <c:if test="${not empty sellerBio}">
          <p class="seller-bio"><c:out value="${sellerBio}"/>
          </p>
        </c:if>
      </div><span class="tag neutral">校园用户</span>
    </section>
    <section data-seller-products><div class="section-heading">
      <h2>正在分享的闲置<span class="count-label">${fn:length(cards)}件在售</span>
      </h2>
    </div>
    <c:choose>
      <c:when test="${not empty cards}">
        <div class="product-grid">
          <c:forEach items="${cards}" var="card"><u:card card="${card}"/>
          </c:forEach>
        </div>
      </c:when>
      <c:otherwise>
        <div class="empty-state">
          <div class="empty-icon"><u:icon name="inventory_2"/>
          </div>
          <h2>这里暂时没有在售闲置</h2>
          <p>可以回到集市，继续发现其他同学分享的好物。</p><a class="button filled" href="${base}/market">返回集市</a>
        </div>
      </c:otherwise>
    </c:choose>
    </section><section class="panel seller-feedback">
      <div class="panel-heading">
        <div>
          <p class="eyebrow">FROM REAL TRADES</p>
          <h2>来自成交的评价</h2>
        </div>
        <c:if test="${feedbackPage.summary.count gt 0}"><span class="rating-score"><u:icon name="star"/>${feedbackPage.summary.average}<small>/ 5 · ${feedbackPage.summary.count}条</small></span>
        </c:if>
      </div>
      <c:choose>
        <c:when test="${not empty feedbackPage.items}">
          <div class="feedback-list">
            <c:forEach items="${feedbackPage.items}" var="entry">
              <article class="feedback-entry">
                <div class="feedback-summary"><strong><c:out value="${entry.buyer}"/></strong><span class="rating-inline"><u:icon name="star"/>${entry.rating}</span><time>${entry.time}</time>
                </div>
                <p class="description"><c:out value="${empty entry.content ? '买家留下了评分。' : entry.content}"/>
                </p><small class="muted">成交商品：<c:out value="${entry.title}"/></small>
              </article>
            </c:forEach>
          </div>
        </c:when>
        <c:otherwise>
          <div class="quiet-state compact-state"><u:icon name="star"/>
            <h3>期待第一条成交评价</h3>
            <p>评价由已完成交易的买家填写。</p>
          </div>
        </c:otherwise>
      </c:choose>
      <c:if test="${feedbackPage.pages gt 1}">
        <nav class="pagination" aria-label="卖家评价分页">
          <c:if test="${feedbackPage.page gt 1}"><a class="button outlined compact" href="${base}/seller?id=${seller.id}&amp;page=${feedbackPage.page - 1}">上一页</a>
          </c:if><span>第${feedbackPage.page} / ${feedbackPage.pages}页</span>
          <c:if test="${feedbackPage.page lt feedbackPage.pages}"><a class="button outlined compact" href="${base}/seller?id=${seller.id}&amp;page=${feedbackPage.page + 1}">下一页</a>
          </c:if>
        </nav>
      </c:if>
    </section>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
