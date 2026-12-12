<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="${listing.title}"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <nav class="breadcrumb" aria-label="当前位置"><a href="${base}/market">闲置集市</a><u:icon name="chevron_right"/><a href="${base}/market?category=${listing.category}">${listing.categoryLabel}</a><u:icon name="chevron_right"/><span>商品详情</span>
    </nav>
    <div class="detail-grid">
      <div>
        <c:set var="galleryTitle" value="${listing.title}"/><c:set var="galleryCompact" value="false"/><%@ include file="partials/gallery.jspf" %>
        <p class="photo-caption"><u:icon name="image"/>商品展示图<span class="footer-dot">·</span>自提或收货时请检查实物</p>
      </div>
      <section class="detail-summary" aria-labelledby="listing-title">
        <div><span class="tag ${listing.available ? 'success' : 'neutral'}"><u:icon name="${listing.available ? 'check_circle' : 'schedule'}"/>${listing.statusLabel}</span><span class="tag neutral">${listing.condition}</span>
        </div>
        <h1 id="listing-title"><c:out value="${listing.title}"/>
        </h1>
        <div class="price-row"><span class="detail-price"><small>¥</small>${listing.price}</span>
          <c:if test="${listing.originalPrice ne listing.price}"><span class="original-price">参考原价 ¥${listing.originalPrice}</span>
          </c:if>
        </div>
        <div class="summary-facts">
          <c:if test="${not empty listing.model}"><div class="fact-row"><u:icon name="sell"/><div><small>品牌与型号</small><c:out value="${listing.model}"/></div></div></c:if>
          <div class="fact-row"><u:icon name="location_on"/>
            <div><small>商品所在校区${listing.pickupSupported ? ' · 建议自提地点' : ''}</small><c:out value="${listing.campus}"/>
              <c:if test="${listing.pickupSupported}"> · <c:out value="${listing.pickupPoint}"/>
              </c:if>
            </div>
          </div>
          <div class="fact-row"><u:icon name="schedule"/>
            <div><small>发布信息</small>${listing.publishedLabel}发布</div>
          </div>
          <div class="fact-row"><u:icon name="sell"/>
            <div><small>分类</small>${listing.categoryLabel}</div>
          </div>
        </div><a class="seller-profile" href="${base}/seller?id=${listing.sellerId}"><span class="avatar avatar-lg ${listing.avatarColor}">${listing.sellerInitial}</span>
        <div><strong><c:out value="${listing.sellerName}"/></strong>
          <p>这件闲置的发布者</p>
        </div><span class="tag neutral">卖家主页 <u:icon name="chevron_right"/></span></a>
        <div class="detail-actions">
          <div class="listing-action-group">
          <c:if test="${not owner and listing.available and (empty actor or (canChatRead and canChatSend))}"><a class="button tonal listing-chat" href="${base}/conversations?listing=${listing.id}"><u:icon name="forum"/>聊一聊</a></c:if>
          <c:choose>
            <c:when test="${owner and capabilities['listing:read']}"><a class="button tonal large" href="${base}/mine"><u:icon name="inventory_2"/>管理我的发布</a>
            </c:when>
            <c:when test="${owner}"><span class="tag neutral">请在个人中心查看账号状态</span>
            </c:when>
            <c:when test="${listing.available and not empty actor and canCreateHere}"><button type="button" class="button filled large" data-open-dialog="trade-dialog"><u:icon name="shopping_bag"/>发起交易</button>
            </c:when>
            <c:when test="${listing.available and empty actor}"><a class="button filled large" href="${base}/login?returnTo=%2Flisting%3Fid%3D${listing.id}">登录后发起交易<u:icon name="arrow_forward"/></a>
            </c:when>
            <c:when test="${listing.available and staffWorkspace}"><span class="tag neutral">工作账号预览</span>
            </c:when>
            <c:otherwise><button class="button tonal large" disabled>${listing.statusLabel}</button>
            </c:otherwise>
          </c:choose>
          </div>
          <c:if test="${not empty actor and canPersonal}">
            <form class="favorite-form" action="${base}/favorite" method="post" data-favorite-form><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="id" value="${listing.id}"><input type="hidden" name="saved" value="${not favorite}"><input type="hidden" name="returnTo" value="/listing?id=${listing.id}"><button class="button tonal listing-save ${favorite ? 'is-saved' : ''}" aria-label="${favorite ? '取消收藏' : '收藏商品'}" aria-pressed="${favorite}"><u:icon name="favorite"/><span data-favorite-label>${favorite ? '已收藏' : '收藏'}</span></button>
            </form>
          </c:if>
        </div>
        <p class="trade-hint"><u:icon name="shield"/>${listing.deliveryLabel} · 确认后完成</p>
      </section>
    </div>
    <section class="detail-content">
      <h2>关于这件好物</h2>
      <p class="description"><c:out value="${listing.description}"/>
      </p>
      <div class="notice ${listing.hasDefects ? 'warning' : ''} spaced"><u:icon name="${listing.hasDefects ? 'info' : 'check_circle'}"/>
        <div><strong>成色与瑕疵说明</strong>
          <c:choose>
            <c:when test="${listing.hasDefects}"><c:out value="${listing.defects}"/>
            </c:when>
            <c:otherwise>卖家当前未声明已知瑕疵。请在交接时结合实物检查和试用。</c:otherwise>
          </c:choose>
        </div>
      </div>
    </section>
    <c:if test="${not empty actor and listing.available and not owner and canCreateHere}">
      <dialog class="dialog" id="trade-dialog"><u:icon name="shopping_bag"/>
        <h2>准备接过这件好物？</h2>
        <p>发起交易后，商品将为本订单预订。选择一种交易方式，卖家接单后按约履行。</p>
        <div class="dialog-product"><img src="${base}/${listing.image}" alt="">
          <div><strong><c:out value="${listing.title}"/></strong><span class="price"><small>¥</small>${listing.price}</span>
          </div>
        </div>
        <form action="${base}/orders" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="create"><input type="hidden" name="listingId" value="${listing.id}"><input type="hidden" name="version" value="${listing.contentVersion}"><input type="hidden" name="requestKey" value="${requestKey}">
          <fieldset class="delivery-choice" data-delivery-choice><legend>本次交易方式</legend>
          <c:if test="${listing.pickupSupported}">
            <label><input type="radio" name="deliveryMethod" value="PICKUP" checked><span><strong>校内自提</strong><br><small><c:out value="${listing.campus}"/> · <c:out value="${listing.pickupPoint}"/></small></span>
            </label>
          </c:if>
          <c:if test="${listing.courierSupported}">
            <label><input type="radio" name="deliveryMethod" value="COURIER" ${not listing.pickupSupported ? 'checked' : ''}><span><strong>快递配送</strong><br><small>卖家包邮 · 按提交时地址寄送</small></span>
            </label>
          </c:if>
          </fieldset>
          <div class="delivery-fields" data-courier-fields ${listing.pickupSupported ? 'hidden' : ''}>
            <c:choose>
              <c:when test="${not empty addresses}">
                <label class="field"><span>收货地址</span>
                  <select name="addressId" aria-label="收货地址">
                    <c:forEach items="${addresses}" var="address">
                      <option value="${address.id}"><c:out value="${address.recipient}"/> · <c:out value="${address.maskedPhone}"/> · <c:out value="${address.fullAddress}"/>
                      </option>
                    </c:forEach>
                  </select>
                </label>
                <p class="muted">地址随订单保存，之后编辑地址簿不会影响本次交易。</p>
              </c:when>
              <c:otherwise>
                <div class="notice warning"><span>请先<a href="${base}/addresses?returnTo=%2Flisting%3Fid%3D${listing.id}">添加收货地址</a>，再选择快递配送。</span>
                </div>
              </c:otherwise>
            </c:choose>
          </div>
          <c:if test="${not empty addresses}">
            <p class="auth-switch"><a href="${base}/addresses?returnTo=%2Flisting%3Fid%3D${listing.id}">管理收货地址</a>
            </p>
          </c:if>
          <div class="dialog-actions"><button type="button" class="button text" data-close-dialog>再想一想</button><button class="button filled" type="submit">确认发起交易<u:icon name="arrow_forward"/></button>
          </div>
        </form>
      </dialog>
    </c:if>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
