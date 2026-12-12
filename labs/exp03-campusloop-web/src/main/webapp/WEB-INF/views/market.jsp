<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %>
<c:set var="pageTitle" value="${favorites ? '我的收藏' : mine ? '我的发布' : '闲置集市'}"/>
<c:set var="marketPath" value="${favorites ? '/favorites' : mine ? '/mine' : '/market'}"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body>
    <%@ include file="partials/header.jspf" %>
    <div data-market-view>
    <c:choose>
      <c:when test="${not favorites and not mine}">
        <section class="hero" aria-labelledby="market-title">
          <div class="hero-copy">
            <p class="eyebrow">好物循环，就在校园</p>
            <h1 id="market-title">好东西，值得再遇见。</h1>
            <p>把闲置分享给需要的同学，让每一件好物继续发光。</p>
            <div class="hero-actions"><a class="button filled" href="${base}/publish"><u:icon name="add"/>发布我的闲置</a><button type="button" class="button outlined" data-random-open><u:icon name="auto_awesome"/>随机好物</button><span class="hero-caption"><u:icon name="handshake"/>校内自提 · 快递配送</span>
            </div>
          </div>
          <div class="loop-art" aria-hidden="true">
            <div class="loop-orbit">
            </div>
            <div class="loop-orbit second">
            </div>
            <div class="loop-box"><img src="${base}/assets/brand.svg" alt="">
            </div><span class="orbit-icon one"><u:icon name="headphones"/></span><span class="orbit-icon two"><u:icon name="menu_book"/></span><span class="orbit-icon three"><u:icon name="photo_camera"/></span><span class="orbit-spark">✧</span>
          </div>
        </section>
      </c:when>
      <c:otherwise>
        <div class="page-heading">
          <div>
            <p class="eyebrow">CAMPUSLOOP / ${favorites ? 'SAVED' : 'MY LISTINGS'}</p>
            <h1><c:out value="${pageTitle}"/>
            </h1>
            <p>${favorites ? '把心动的好物留在这里，慢慢挑选。' : '从发布到交接，照顾好每一件闲置。'}</p>
          </div>
          <c:if test="${mine}"><a class="button filled" href="${base}/publish"><u:icon name="add"/>发布闲置</a>
          </c:if>
        </div>
      </c:otherwise>
    </c:choose>
    <div class="category-row" aria-label="商品分类">
      <c:set var="codes" value="${fn:split('all,digital,books,life,sports,other', ',')}"/><c:set var="names" value="${fn:split('全部好物,数码设备,书籍文具,生活用品,运动户外,其他好物', ',')}"/><c:set var="icons" value="${fn:split('grid_view,laptop,menu_book,chair,sports_basketball,palette', ',')}"/>
      <c:forEach items="${codes}" var="code" varStatus="loop"><c:set var="value" value="${code eq 'all' ? '' : code}"/><c:url var="categoryUrl" value="${marketPath}"><c:param name="category" value="${value}"/><c:param name="q" value="${keyword}"/><c:param name="campus" value="${campus}"/><c:param name="budget" value="${budget}"/><c:param name="condition" value="${condition}"/><c:param name="delivery" value="${delivery}"/><c:param name="sort" value="${sort}"/><c:param name="strategy" value="${strategy}"/><c:param name="pickup" value="${pickup}"/></c:url><a class="chip ${category eq value ? 'selected' : ''}" href="${categoryUrl}" ${category eq value ? 'aria-current="true"' : ''}><u:icon name="${icons[loop.index]}"/>${names[loop.index]}</a>
      </c:forEach>
      <button class="chip filter-trigger" type="button" data-open-dialog="filter-dialog"><u:icon name="tune"/>筛选${not empty budget or not empty campus or not empty condition or not empty delivery ? ' · 已设置' : ''}</button>
    </div>
    <c:if test="${not empty keyword or not empty budget or not empty campus or not empty condition or not empty delivery}">
      <div class="active-filters"><span>
        <c:if test="${not empty keyword}">“<c:out value="${keyword}"/>” </c:if>
        <c:if test="${not empty campus}">${campus} </c:if>
        <c:if test="${not empty budget}">¥${budget}以内 </c:if>
        <c:if test="${not empty condition}">${condition} </c:if><c:if test="${not empty delivery}">${delivery eq 'PICKUP' ? '支持校内自提' : '支持快递配送'}</c:if></span><a href="${base}${marketPath}">清除条件</a>
      </div>
    </c:if>
    <div class="market-toolbar">
      <h2>${matching ? '偏好排序' : favorites ? '收藏的好物' : mine ? '我的商品' : empty keyword and empty category and sort eq 'latest' ? '新鲜上架' : '发现好物'}<span class="count-label">${total}件商品</span>
      </h2>
          <form action="${base}${marketPath}" method="get" class="sort-control"><input type="hidden" name="q" value="<c:out value='${keyword}'/>"><input type="hidden" name="category" value="${category}"><input type="hidden" name="campus" value="${campus}"><input type="hidden" name="budget" value="${budget}"><input type="hidden" name="condition" value="${condition}"><input type="hidden" name="delivery" value="${delivery}"><input type="hidden" name="strategy" value="${strategy}"><input type="hidden" name="pickup" value="<c:out value='${pickup}'/>">
            <label for="sort-select">排序</label>
            <select id="sort-select" name="sort" data-market-sort>
              <option value="relevance" ${sort eq 'relevance' ? 'selected' : ''}>相关度优先</option>
              <option value="latest" ${sort eq 'latest' ? 'selected' : ''}>最新发布</option>
              <option value="price-low" ${sort eq 'price-low' ? 'selected' : ''}>价格从低到高</option>
              <option value="price-high" ${sort eq 'price-high' ? 'selected' : ''}>价格从高到低</option>
              <c:if test="${not favorites and not mine}"><option value="preferred" ${matching ? 'selected' : ''}>偏好优先</option></c:if>
            </select><noscript><button>应用</button></noscript>
          </form>
    </div>
    <c:if test="${matching}"><div class="preference-note"><u:icon name="tune"/><p>${empty budget and empty pickup ? '当前按成色排序。设置预算或自提地点，让结果更贴合你的需求。' : '已按'}<c:if test="${not empty budget or not empty pickup}">${strategyLabel}排列，展开商品分数可查看依据。</c:if></p><button type="button" class="button text compact" data-open-dialog="filter-dialog">调整偏好</button></div></c:if>
    <c:choose>
      <c:when test="${not empty cards}">
        <div class="product-grid">
          <c:forEach items="${cards}" var="card"><u:card card="${card}"/>
          </c:forEach>
        </div>
      </c:when>
      <c:otherwise>
        <div class="empty-state">
          <div class="empty-icon"><u:icon name="${favorites ? 'favorite' : mine ? 'inventory_2' : 'search'}"/>
          </div>
          <h2>${favorites ? '先收藏一件心动的好物吧' : mine ? '你的第一件闲置，准备好了吗？' : '还没有找到合适的好物'}</h2>
          <p>${mine ? '拍一张清晰照片，写下成色与使用痕迹，让下一位主人更了解它。' : favorites ? '逛逛集市，点击商品上的爱心，就能把它留在这里。' : '试试更宽的预算或其他分类，也可以清除条件重新逛逛。'}</p><a class="button filled" href="${base}${mine ? '/publish' : '/market'}">${mine ? '发布我的闲置' : '去集市看看'}<u:icon name="arrow_forward"/></a>
        </div>
      </c:otherwise>
    </c:choose>
    <c:if test="${pageCount gt 1}">
      <nav class="pagination" aria-label="翻页">
        <c:forEach begin="1" end="${pageCount}" var="p"><c:url var="pageUrl" value="${marketPath}"><c:param name="page" value="${p}"/><c:param name="q" value="${keyword}"/><c:param name="category" value="${category}"/><c:param name="campus" value="${campus}"/><c:param name="budget" value="${budget}"/><c:param name="condition" value="${condition}"/><c:param name="delivery" value="${delivery}"/><c:param name="sort" value="${sort}"/><c:param name="strategy" value="${strategy}"/><c:param name="pickup" value="${pickup}"/></c:url><a class="chip ${p eq pageNumber ? 'selected' : ''}" href="${pageUrl}">${p}</a>
        </c:forEach>
      </nav>
    </c:if>
    <dialog class="dialog" id="filter-dialog">
      <div class="dialog-heading">
        <h2>筛选好物</h2><button type="button" class="icon-button" data-close-dialog aria-label="关闭筛选"><u:icon name="close"/></button>
      </div>
      <form action="${base}${marketPath}" method="get"><input type="hidden" name="q" value="<c:out value='${keyword}'/>"><input type="hidden" name="category" value="${category}"><input type="hidden" name="sort" value="${sort}">
        <p class="muted">按预算、校区、成色和交易方式缩小范围。</p>
        <div class="field-row">
          <label class="field"><span>预算上限 / 元</span><input type="number" min="0.01" max="99999999.99" step="0.01" name="budget" placeholder="不限" value="${budget}">
          </label>
          <label class="field"><span>商品所在校区</span>
            <select aria-label="商品所在校区" name="campus">
              <option value="">全部校区</option>
              <option ${campus eq '虎溪校区' ? 'selected' : ''}>虎溪校区</option>
              <option ${campus eq '沙坪坝校区' ? 'selected' : ''}>沙坪坝校区</option>
            </select>
          </label>
        </div>
        <label class="field"><span>商品成色</span>
          <select aria-label="商品成色" name="condition">
            <option value="">全部成色</option>
            <option ${condition eq '近新' ? 'selected' : ''}>近新</option>
            <option ${condition eq '良好' ? 'selected' : ''}>良好</option>
            <option ${condition eq '可用' ? 'selected' : ''}>可用</option>
          </select>
        </label>
        <label class="field"><span>交易方式</span><select aria-label="交易方式" name="delivery"><option value="">不限方式</option><option value="PICKUP" ${delivery eq 'PICKUP' ? 'selected' : ''}>支持校内自提</option><option value="COURIER" ${delivery eq 'COURIER' ? 'selected' : ''}>支持快递配送</option></select></label>
        <c:if test="${matching}">
          <label class="field"><span>偏好的自提地点</span>
            <select aria-label="偏好的自提地点" name="pickup">
              <option value="">暂不设置</option>
              <option ${pickup eq '图书馆南门' ? 'selected' : ''}>图书馆南门</option>
              <option ${pickup eq '第一教学楼' ? 'selected' : ''}>第一教学楼</option>
              <option ${pickup eq '竹园食堂前' ? 'selected' : ''}>竹园食堂前</option>
              <option ${pickup eq '主教学楼前' ? 'selected' : ''}>主教学楼前</option>
            </select><small>支持自提且地点一致的商品获得地点加分。</small>
          </label>
          <label class="field"><span>更看重什么？</span>
            <select aria-label="更看重什么？" name="strategy">
              <option value="CONDITION_FIRST" ${strategy eq 'CONDITION_FIRST' ? 'selected' : ''}>成色优先</option>
              <option value="BUDGET_FIRST" ${strategy eq 'BUDGET_FIRST' ? 'selected' : ''}>预算优先</option>
              <option value="LOCATION_FIRST" ${strategy eq 'LOCATION_FIRST' ? 'selected' : ''}>地点优先</option>
            </select>
          </label>
        </c:if>
        <c:if test="${not matching}"><input type="hidden" name="strategy" value="${strategy}"><input type="hidden" name="pickup" value="<c:out value='${pickup}'/>"></c:if>
        <div class="dialog-actions"><a class="button text" href="${base}${marketPath}">重置</a><button class="button filled" type="submit">应用筛选</button>
        </div>
      </form>
    </dialog>
    </div>
    <c:if test="${not favorites and not mine}">
      <dialog class="dialog random-good-dialog" id="random-good-dialog" data-random-dialog data-endpoint="${base}/random-good" aria-labelledby="random-good-title">
        <div class="dialog-heading"><h2 id="random-good-title">随机好物</h2><button type="button" class="icon-button" data-close-dialog aria-label="关闭随机好物"><u:icon name="close"/></button></div>
        <div class="random-good-content">
          <p class="random-good-status" role="status" data-random-status>正在寻找好物…</p>
          <article data-random-item hidden>
            <img class="random-good-image" data-random-image alt="" width="600" height="450">
            <div class="random-good-meta"><span data-random-category></span><span data-random-condition></span></div>
            <h3 data-random-title></h3>
            <div class="price-row"><span class="price"><small>¥</small><span data-random-price></span></span><span class="original-price" data-random-original></span></div>
            <p class="random-good-location" data-random-location></p>
            <p class="random-good-seller" data-random-seller></p>
          </article>
        </div>
        <div class="dialog-actions"><button type="button" class="button outlined" data-random-refresh><u:icon name="refresh"/>刷新</button><a class="button filled" data-random-detail hidden>详情<u:icon name="arrow_forward"/></a></div>
      </dialog>
    </c:if>
    <%@ include file="partials/footer.jspf" %>
    <script src="${base}/assets/market.js?v=2" defer></script>
  </body>
</html>
