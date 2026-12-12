<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="商品审核"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / REVIEW</p>
        <h1>让真实的信息，先被看见。</h1>
        <p>查看商品描述、照片与瑕疵声明，独立完成审核。</p>
      </div><span class="tag pending">${reviewPage.total}件待审核</span>
    </div>
    <form method="get" action="${base}/review" class="review-filter">
      <label class="field"><span>商品所在校区</span>
        <select name="campus" aria-label="筛选商品校区">
          <option value="">全部校区</option>
          <c:forEach items="${campusOptions}" var="campus">
            <option ${reviewCampus eq campus ? 'selected' : ''}><c:out value="${campus}"/>
            </option>
          </c:forEach>
        </select>
      </label><button class="button tonal compact">筛选</button>
    </form>
    <c:choose>
      <c:when test="${not empty reviewListings}">
        <div class="review-list">
          <c:forEach items="${reviewListings}" var="item">
            <article class="panel review-card"><img src="${base}/${item.image}" alt="<c:out value='${item.title}'/>">
              <div>
                <h3><a href="${base}/review?id=${item.id}"><c:out value="${item.title}"/></a>
                </h3>
                <p><c:out value="${item.sellerName}"/> · ${item.categoryLabel} · ${item.condition} · ¥${item.price}</p>
                <p class="review-meta">${item.campus}<span class="footer-dot">·</span>${item.publishedLabel}提交<span class="footer-dot">·</span>第${item.contentVersion}版<span class="footer-dot">·</span>${item.deliveryLabel}</p>
              </div>
              <div class="review-actions">
                <a class="button filled compact" href="${base}/review?id=${item.id}">审阅商品<u:icon name="arrow_forward"/></a>
              </div>
            </article>
          </c:forEach>
        </div>
      </c:when>
      <c:otherwise>
        <div class="empty-state">
          <div class="empty-icon"><u:icon name="task_alt"/>
          </div>
          <h2>当前范围内暂无待审核商品</h2>
          <p>有新的商品提交后，会显示在这里。</p><a class="button tonal" href="${base}/review">刷新审核队列</a>
        </div>
      </c:otherwise>
    </c:choose>
    <c:if test="${reviewPage.pages gt 1}">
      <nav class="pagination" aria-label="审核列表分页">
        <c:if test="${reviewPage.page gt 1}"><c:url var="previousReview" value="/review"><c:param name="page" value="${reviewPage.page - 1}"/><c:param name="campus" value="${reviewCampus}"/></c:url><a class="button outlined compact" href="${previousReview}">上一页</a>
        </c:if><span>第${reviewPage.page} / ${reviewPage.pages}页</span>
        <c:if test="${reviewPage.page lt reviewPage.pages}"><c:url var="nextReview" value="/review"><c:param name="page" value="${reviewPage.page + 1}"/><c:param name="campus" value="${reviewCampus}"/></c:url><a class="button outlined compact" href="${nextReview}">下一页</a>
        </c:if>
      </nav>
    </c:if>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
