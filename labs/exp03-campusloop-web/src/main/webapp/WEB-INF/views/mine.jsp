<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="我的发布"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <c:if test="${actor.frozen}">
      <div class="notice warning spaced"><u:icon name="info"/><span>当前账号暂停新增交易，已有订单可继续履约。恢复交易资格后，可在这里重新提交商品审核。</span>
      </div>
    </c:if>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / MY LISTINGS</p>
        <h1>每件闲置，都有下一站。</h1>
        <p>${workspace.counts.AVAILABLE}件在售，${workspace.counts.PENDING_REVIEW}件等待审核。在这里管理发布与修改进度。</p>
      </div>
      <c:if test="${canPublish}"><a class="button filled" href="${base}/publish"><u:icon name="add"/>发布闲置</a>
      </c:if>
    </div>
    <nav class="tabs listing-tabs" aria-label="发布状态">
      <a class="tab ${status eq 'all' ? 'active' : ''}" href="${base}/mine">全部<span>${workspace.counts.all}</span></a>
      <a class="tab ${status eq 'AVAILABLE' ? 'active' : ''}" href="${base}/mine?status=AVAILABLE">在售<span>${workspace.counts.AVAILABLE}</span></a>
      <a class="tab ${status eq 'PENDING_REVIEW' ? 'active' : ''}" href="${base}/mine?status=PENDING_REVIEW">待审核<span>${workspace.counts.PENDING_REVIEW}</span></a>
      <a class="tab ${status eq 'WITHDRAWN' ? 'active' : ''}" href="${base}/mine?status=WITHDRAWN">已下架<span>${workspace.counts.WITHDRAWN}</span></a>
      <a class="tab ${status eq 'RESERVED' ? 'active' : ''}" href="${base}/mine?status=RESERVED">已预订<span>${workspace.counts.RESERVED}</span></a>
      <a class="tab ${status eq 'SOLD' ? 'active' : ''}" href="${base}/mine?status=SOLD">已售出<span>${workspace.counts.SOLD}</span></a>
    </nav>
    <c:choose>
      <c:when test="${not empty workspace.items}">
        <div class="manage-list">
          <c:forEach items="${workspace.items}" var="entry"><c:set var="item" value="${entry.listing}"/>
            <article class="listing-manage-card"><a class="manage-photo${item.status eq 'SOLD' ? ' is-sold' : ''}" href="${base}/listing?id=${item.id}"><img src="${base}/${item.image}" alt="<c:out value='${item.title}'/>" loading="lazy"><c:if test="${item.status eq 'SOLD'}"><span class="sold-overlay" aria-hidden="true"><span>已售出</span></span></c:if></a>
              <div class="manage-body">
                <div class="manage-title">
                  <h2><a href="${base}/listing?id=${item.id}"><c:out value="${item.title}"/></a>
                  </h2><span class="tag ${item.status eq 'AVAILABLE' ? 'success' : item.status eq 'PENDING_REVIEW' ? 'pending' : 'neutral'}">${item.statusLabel}</span>
                </div>
                <p class="muted">${item.categoryLabel}<span class="footer-dot">·</span>${item.condition}<span class="footer-dot">·</span>${item.campus} · <c:out value="${item.pickupPoint}"/>
                </p>
                <c:if test="${not empty entry.reason and item.status eq 'WITHDRAWN'}">
                  <p class="return-reason"><u:icon name="info"/><span>修改建议：<c:out value="${entry.reason}"/></span>
                  </p>
                </c:if>
                <p class="manage-date">${item.publishedLabel}发布</p>
                <div class="manage-actions">
                  <c:choose>
                    <c:when test="${item.status eq 'WITHDRAWN' and entry.canResubmit}"><a class="button tonal compact" href="${base}/edit?id=${item.id}"><u:icon name="edit"/>修改并重新提交</a>
                    </c:when>
                    <c:when test="${(item.status eq 'AVAILABLE' or item.status eq 'PENDING_REVIEW') and entry.canEdit}"><button type="button" class="button outlined compact" data-withdraw-id="${item.id}" data-withdraw-version="${item.rowVersion}" data-withdraw-title="<c:out value='${item.title}'/>">撤回商品</button>
                    </c:when>
                    <c:when test="${not empty entry.orderId and capabilities['order:read']}"><a class="button tonal compact" href="${base}/orders?id=${entry.orderId}">查看进行中交易<u:icon name="arrow_forward"/></a>
                    </c:when>
                  </c:choose>
                  <c:if test="${item.status eq 'WITHDRAWN' and entry.canEdit}"><button type="button" class="button text compact danger-text" data-delete-id="${item.id}" data-delete-version="${item.rowVersion}" data-delete-title="<c:out value='${item.title}'/>"><u:icon name="delete"/>删除商品</button>
                  </c:if><a class="button text compact" href="${base}/listing?id=${item.id}">详情与处理记录<u:icon name="chevron_right"/></a>
                </div>
              </div><span class="price manage-price"><small>¥</small>${item.price}</span>
            </article>
          </c:forEach>
        </div>
      </c:when>
      <c:otherwise>
        <div class="empty-state">
          <div class="empty-icon"><u:icon name="inventory_2"/>
          </div>
          <h2>${workspace.counts.all eq 0 ? '从第一件闲置开始吧' : '这个状态下还没有商品'}</h2>
          <p>${workspace.counts.all eq 0 ? '整理一件用不到的好物，为它找到下一位主人。' : '可以切换其他状态，查看发布与交接进度。'}</p><a class="button filled" href="${base}/${workspace.counts.all eq 0 ? 'publish' : 'mine'}">${workspace.counts.all eq 0 ? '发布一件闲置' : '查看全部发布'}<u:icon name="arrow_forward"/></a>
        </div>
      </c:otherwise>
    </c:choose>
    <c:if test="${workspace.pages gt 1}">
      <nav class="pagination" aria-label="发布列表分页">
        <c:if test="${workspace.page gt 1}"><a class="button outlined compact" href="${base}/mine?status=${status}&amp;page=${workspace.page - 1}">上一页</a>
        </c:if><span>第${workspace.page} / ${workspace.pages}页 · 共${workspace.total}件</span>
        <c:if test="${workspace.page lt workspace.pages}"><a class="button outlined compact" href="${base}/mine?status=${status}&amp;page=${workspace.page + 1}">下一页</a>
        </c:if>
      </nav>
    </c:if>
    <dialog class="dialog" id="withdraw-dialog"><u:icon name="inventory_2"/>
      <h2>撤回这件商品？</h2>
      <p data-withdraw-label>
      </p>
      <p>撤回后可以修改内容，再重新提交审核。</p>
      <form action="${base}/mine" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="withdraw"><input type="hidden" name="id"><input type="hidden" name="version">
        <div class="dialog-actions"><button type="button" class="button text" data-close-dialog>保留当前发布</button><button class="button filled">确认撤回</button>
        </div>
      </form>
    </dialog>
    <dialog class="dialog" id="delete-listing-dialog" aria-labelledby="delete-listing-title"><u:icon name="delete"/>
      <h2 id="delete-listing-title">删除这件商品？</h2>
      <p data-delete-label></p>
      <p>删除后会从发布列表移除，无法重新上架。已有订单和咨询会保留。</p>
      <form action="${base}/mine" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="delete"><input type="hidden" name="id"><input type="hidden" name="version">
        <div class="dialog-actions"><button type="button" class="button text" data-close-dialog autofocus>取消</button><button class="button outlined danger-text">确认删除</button>
        </div>
      </form>
    </dialog>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
