<%@ tag pageEncoding="UTF-8" body-content="empty" %>
<%@ attribute name="card" required="true" type="campusloop.web.ListingCard" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="u" tagdir="/WEB-INF/tags" %>
<c:set var="item" value="${card.listing}"/><c:set var="base" value="${pageContext.request.contextPath}"/>
<article class="product-card${item.status eq 'SOLD' ? ' is-sold' : ''}" data-listing-id="${item.id}">
  <div class="product-photo">
    <a href="${base}/listing?id=${item.id}" tabindex="-1" aria-hidden="true"><img src="${base}/${item.image}" alt="" loading="lazy" width="600" height="450"></a>
    <c:if test="${item.status eq 'SOLD'}"><span class="sold-overlay" aria-hidden="true"><span>已售出</span></span></c:if>
    <c:choose>
      <c:when test="${not empty actor and item.sellerId eq actor.id}"><a class="icon-button favorite-button" href="${base}/mine" aria-label="管理我的发布：<c:out value='${item.title}'/>"><u:icon name="edit"/></a></c:when>
      <c:when test="${not empty actor and canPersonal}">
        <form action="${base}/favorite" method="post" class="favorite-form" data-favorite-form>
          <input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="id" value="${item.id}">
          <input type="hidden" name="saved" value="${not card.favorite}"><input type="hidden" name="returnTo" value="${pageContext.request.servletPath}">
          <button class="icon-button favorite-button ${card.favorite ? 'is-saved' : ''}" aria-label="${card.favorite ? '取消收藏' : '收藏'}：<c:out value='${item.title}'/>" aria-pressed="${card.favorite}"><u:icon name="favorite"/></button>
        </form>
      </c:when>
      <c:otherwise><a class="icon-button favorite-button" href="${base}/${empty actor ? 'login?returnTo=%2Ffavorites' : 'access'}" aria-label="${empty actor ? '登录后收藏' : '查看收藏所需权限'}"><u:icon name="favorite"/></a>
      </c:otherwise>
    </c:choose>
    <c:if test="${not empty actor and actor.student and canPersonal}"><button type="button" class="icon-button more-button" data-product-menu data-seller-id="${item.sellerId}" data-owned="${item.sellerId eq actor.id}" aria-label="更多操作：<c:out value='${item.title}'/>" aria-haspopup="menu" aria-expanded="false" aria-controls="product-actions-menu"><u:icon name="more_vert"/></button></c:if>
  </div>
  <div class="product-body">
    <div class="product-meta"><span>${item.categoryLabel}</span>
      <c:if test="${not empty actor and item.sellerId eq actor.id}"><span class="own-listing-label">我发布的</span></c:if>
      <c:if test="${not item.available}"><span class="status-text">${item.statusLabel}</span>
      </c:if>
    </div>
    <h3><a href="${base}/listing?id=${item.id}"><c:out value="${item.title}"/></a>
    </h3>
    <div class="price-row"><span class="price"><small>¥</small>${item.price}</span>
      <c:if test="${item.originalPrice ne item.price}"><span class="original-price">¥${item.originalPrice}</span>
      </c:if>
    </div>
    <p class="product-location"><u:icon name="location_on"/><span><c:out value="${item.campus}"/> · <c:out value="${item.pickupPoint}"/></span>
    </p>
    <p class="product-attributes"><span>${item.condition}</span><c:if test="${not empty item.model}"><span><c:out value="${item.model}"/></span></c:if><c:if test="${item.hasDefects}"><span><c:out value="${item.wearSummary}"/></span></c:if></p>
    <div class="seller-line"><span class="avatar avatar-xs ${item.avatarColor}">${item.sellerInitial}</span><a href="${base}/seller?id=${item.sellerId}" class="seller-link"><c:out value="${item.sellerName}"/></a><span class="published">${item.publishedLabel}发布</span>
    </div>
    <c:if test="${card.scored}"><details class="score-details"><summary><span><u:icon name="auto_awesome"/>偏好匹配</span><strong>${card.scoreText}<small>分</small></strong></summary>
      <div class="score-content"><span>预算节余 <b>${card.priceContribution}</b></span><span>成色贡献 <b>${card.conditionContribution}</b></span><span>地点贡献 <b>${card.locationContribution}</b></span>
        <p><c:out value="${card.breakdown}"/>
        </p>
      </div></details>
    </c:if>
  </div>
</article>
