<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="${order.number}"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <c:set var="orderListPath" value="${observer ? '/transactions' : '/orders'}"/><c:set var="orderListLabel" value="${observer ? '交易查阅' : '我的交易'}"/>
    <nav class="breadcrumb" aria-label="当前位置"><a href="${base}${orderListPath}">${orderListLabel}</a><u:icon name="chevron_right"/><span>订单详情</span>
    </nav>
    <div class="page-heading order-heading">
      <div>
        <h1>每一步，都有迹可循。</h1><span class="mono">${order.number}</span>
      </div><a class="button text compact" href="${base}${orderListPath}"><u:icon name="arrow_back"/>返回${orderListLabel}</a>
    </div>
    <c:if test="${not empty feedbackError}">
      <div class="notice error form-error" role="alert"><u:icon name="info"/><span><c:out value="${feedbackError}"/></span>
      </div>
    </c:if>
    <c:if test="${observer}">
      <div class="notice spaced"><u:icon name="visibility"/><span>当前为授权查阅视角，履约操作由交易参与人完成。</span>
      </div>
    </c:if>
    <section class="order-progress" aria-label="交易进度">
      <div class="progress-status"><span class="status-symbol"><u:icon name="${order.status.step eq 3 ? 'check_circle' : order.status.step eq -1 ? 'close' : 'handshake'}"/></span>
        <div><strong>${order.statusLabel}</strong>
          <p>
            <c:choose>
              <c:when test="${order.status.step eq 0}">商品已经预订，接下来由卖家确认是否接单。</c:when>
              <c:when test="${order.status.step eq 1}">${order.courier ? '卖家已接单，等待按订单收货地址寄出商品。' : '卖家已接单，请双方确认安排，在约定地点当面交接。'}</c:when>
              <c:when test="${order.status.step eq 2}">卖家已标记交付，请买家检查商品后确认完成。</c:when>
              <c:when test="${order.status.step eq 3}">谢谢你让好物继续循环，这笔交易已完整留痕。</c:when>
              <c:otherwise>本订单已结束，过程记录保留在下方。</c:otherwise>
            </c:choose>
          </p>
        </div>
      </div>
      <c:if test="${order.status.step eq 0}">
        <p class="order-deadline"><u:icon name="schedule"/>接单截止：${order.deadlineLabel}${acceptanceExpired ? ' · 正在自动关闭' : ' · 超时将释放预订'}</p>
      </c:if>
      <c:if test="${order.status.step ge 0}">
        <div class="stepper"><c:set var="stepLabels" value="${fn:split(order.courier ? '发起交易,卖家接单,快递发货,确认收货' : '发起交易,卖家接单,见面交接,确认完成', ',')}"/>
          <c:forEach items="${stepLabels}" var="label" varStatus="loop">
            <div class="step ${order.status.step eq 3 or order.status.step gt loop.index ? 'done' : order.status.step eq loop.index ? 'current' : ''}"><span class="step-dot">
              <c:choose>
                <c:when test="${order.status.step eq 3 or order.status.step gt loop.index}"><u:icon name="check"/>
                </c:when>
                <c:otherwise>${loop.index + 1}</c:otherwise>
              </c:choose></span><span>${label}</span>
            </div>
          </c:forEach>
        </div>
      </c:if>
    </section>
    <div class="order-columns">
      <div class="order-main">
        <section class="panel">
          <div class="panel-heading">
            <h2>交易的好物</h2><span class="tag neutral">下单快照</span>
          </div>
          <div class="order-product"><c:choose>
            <c:when test="${orderListingVisible}"><a href="${base}/listing?id=${order.listingId}"><img src="${base}/${order.image}" alt="<c:out value='${order.title}'/>"></a></c:when>
            <c:otherwise><img src="${base}/${order.image}" alt="<c:out value='${order.title}'/>"></c:otherwise>
          </c:choose>
            <div>
              <h3><c:out value="${order.title}"/>
              </h3>
              <p>${order.condition}<span class="footer-dot">·</span>${order.campus}</p><span class="price"><small>¥</small>${order.price}</span>
            </div>
          </div>
          <c:if test="${fn:length(galleryImages) gt 1}">
            <p class="snapshot-gallery-label">下单时的${fn:length(galleryImages)}张照片</p><c:set var="galleryTitle" value="${order.title} · 下单图片快照"/><c:set var="galleryCompact" value="true"/><%@ include file="partials/gallery.jspf" %>
          </c:if>
          <dl class="key-values"><c:if test="${not empty order.model}"><dt>品牌与型号</dt><dd><c:out value="${order.model}"/></dd></c:if><dt>交易方式</dt><dd>${order.deliveryLabel}</dd><dt>商品所在校区</dt><dd><c:out value="${order.campus}"/></dd>
            <c:if test="${not order.courier}"><dt>自提地点</dt><dd><c:out value="${order.pickup}"/></dd>
            </c:if><dt>下单时间</dt><dd class="mono">${order.createdLabel}</dd><dt>瑕疵声明</dt><dd><c:out value="${empty order.defects ? '下单时未声明已知瑕疵' : order.defects}"/></dd>
          </dl>
        </section>
        <c:if test="${order.courier and not observer}">
          <section class="panel">
            <div class="panel-heading">
              <h2>配送信息</h2><span class="tag neutral">地址快照 · 卖家包邮</span>
            </div>
            <div class="delivery-summary">
              <h3><u:icon name="location_on"/>收货地址</h3>
              <p><strong><c:out value="${delivery.receiverName}"/></strong> <span class="mono"><c:out value="${delivery.receiverPhone}"/></span>
              </p>
              <p><c:out value="${delivery.receiverAddress}"/>
              </p>
            </div>
            <c:choose>
              <c:when test="${not empty delivery.tracking}">
                <dl class="key-values"><dt>快递公司</dt><dd><c:out value="${delivery.carrier}"/></dd><dt>运单号</dt><dd class="mono"><c:out value="${delivery.tracking}"/></dd><dt>发货时间</dt><dd class="mono"><c:out value="${delivery.shippedAt}"/></dd><dt>寄件人</dt><dd><c:out value="${delivery.senderName}"/> <c:out value="${delivery.senderPhone}"/></dd><dt>寄件地址</dt><dd><c:out value="${delivery.senderAddress}"/></dd>
                </dl>
                <p class="muted">运单由卖家填写，可通过快递公司官方渠道查询。</p>
              </c:when>
              <c:otherwise>
                <p class="muted">卖家发货后，快递公司、运单号与寄件信息将显示在这里。</p>
              </c:otherwise>
            </c:choose>
          </section>
        </c:if>
        <section class="panel">
          <div class="panel-heading">
            <h2>交易动态</h2><u:icon name="history"/>
          </div>
          <ol class="timeline">
            <c:forEach items="${events}" var="event">
              <li><span class="timeline-dot"></span>
                <div class="timeline-header"><strong><c:out value="${event.label}"/></strong><time>${event.time}</time>
                </div>
                <p><c:out value="${event.description}"/><br><c:out value="${event.actor}"/>
                </p>
              </li>
            </c:forEach>
          </ol>
        </section>
        <c:if test="${order.status.step eq 3}">
          <section class="panel feedback-panel" id="feedback">
            <div class="panel-heading">
              <h2>成交评价</h2><u:icon name="star"/>
            </div>
            <c:choose>
              <c:when test="${canFeedback}">
                <p class="muted">分享商品是否如实描述、交接是否顺利，让下一位同学多一份参考。</p>
                <form action="${base}/feedback" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="orderId" value="${order.id}">
                  <fieldset class="rating-options"><legend>本次体验评分</legend>
                  <c:forEach begin="1" end="5" var="rating">
                    <label><input type="radio" name="rating" value="${rating}" ${param.rating eq rating ? 'checked' : ''} required><span><u:icon name="star"/>${rating}</span><small>${rating eq 1 ? '有待改进' : rating eq 2 ? '不太满意' : rating eq 3 ? '体验尚可' : rating eq 4 ? '比较满意' : '非常满意'}</small>
                    </label>
                  </c:forEach></fieldset>
                  <label class="field"><span>说说这次交接</span><textarea name="content" maxlength="500" rows="3" placeholder="商品状态、交接体验，或想给其他同学的建议。"><c:out value="${param.content}"/></textarea><small>最多500字，提交后保留为本笔交易的评价记录。</small>
                  </label><button class="button filled">发布评价<u:icon name="check"/></button>
                </form>
              </c:when>
              <c:when test="${not empty feedback}">
                <div class="feedback-summary"><span class="rating-score"><u:icon name="star"/>${feedback.rating}<small>/ 5</small></span><span class="muted"><c:out value="${feedback.buyer}"/> · ${feedback.time}</span>
                </div>
                <p class="description"><c:out value="${feedback.visible ? (empty feedback.content ? '买家留下了评分。' : feedback.content) : '该评价已由管理员隐藏。'}"/>
                </p>
              </c:when>
              <c:otherwise>
                <p class="muted">等待买家为这次交接留下评价。</p>
              </c:otherwise>
            </c:choose>
          </section>
        </c:if>
      </div>
      <aside class="order-side">
        <section class="panel next-action">
          <p class="eyebrow">接下来</p>
          <h2>
            <c:choose>
              <c:when test="${acceptanceExpired}">接单时限已到</c:when>
              <c:when test="${canAccept}">轮到你接单了</c:when>
              <c:when test="${canHandover}">${order.courier ? '准备好发货了吗？' : '准备好交接了吗？'}</c:when>
              <c:when test="${canConfirm}">好物收到，确认一下</c:when>
              <c:when test="${order.status.step eq 0}">等待卖家接单</c:when>
              <c:when test="${order.status.step eq 1}">${order.courier ? '等待卖家寄出商品' : observer ? '等待双方见面交接' : '约个方便的时间见面'}</c:when>
              <c:when test="${order.status.step eq 2}">等待买家确认</c:when>
              <c:when test="${order.status.step eq 3}">这次循环，圆满完成</c:when>
              <c:otherwise>交易已结束</c:otherwise>
            </c:choose>
          </h2>
          <p>
            <c:choose>
              <c:when test="${acceptanceExpired}">系统正在回收这笔预订。稍后刷新可查看关闭结果。</c:when>
              <c:when test="${observer}">当前进度由交易双方更新，可在此查看商品快照与过程记录。</c:when>
              <c:when test="${canAccept}">${order.courier ? '核对商品快照、收货地址与包邮约定，确认能够履约后接单。' : '查看商品快照与自提地点，确认能够履约后接单。'}</c:when>
              <c:when test="${canHandover}">${order.courier ? '实际寄出后，填写寄件地址、快递公司与运单号，确认发货。' : '请在实际完成见面交接后，再标记商品已交付。'}</c:when>
              <c:when test="${canConfirm}">收到商品并完成检查后，确认结束这笔交易。</c:when>
              <c:when test="${order.status.step eq 1}">
                <c:choose>
                  <c:when test="${order.courier}">卖家会按本次订单保存的地址寄送，发货后可以查看运单信息。</c:when>
                  <c:otherwise>自提地点是“<c:out value="${order.pickup}"/>”。见面时先检查商品，再由卖家标记交付。</c:otherwise>
                </c:choose>
              </c:when>
              <c:when test="${canFeedback}">为这次交接留下真实评价，帮助其他同学了解好物分享者。</c:when>
              <c:when test="${order.status.step eq 3}">你可以回看商品快照、评价与交易动态。</c:when>
              <c:otherwise>
                <c:choose>
                  <c:when test="${order.status.step eq 0}">卖家接单后，按所选方式安排交付。进度更新时会收到通知。</c:when>
                  <c:when test="${order.status.step eq 2}">商品已交付，接下来由买家检查并确认。进度更新时会收到通知。</c:when>
                  <c:otherwise>你可以回看这笔订单的商品快照与过程记录。</c:otherwise>
                </c:choose>
              </c:otherwise>
            </c:choose>
          </p>
          <c:if test="${canAccept or canHandover or canConfirm}"><button type="button" class="button filled" data-open-dialog="action-dialog">${canAccept ? '确认接单' : canHandover ? (order.courier ? '填写信息并发货' : '标记已交付') : '确认交易完成'}<u:icon name="arrow_forward"/></button>
          </c:if>
          <c:if test="${canFeedback}"><a class="button filled" href="#feedback">留下成交评价<u:icon name="star"/></a>
          </c:if>
          <c:if test="${order.status.terminal and not canFeedback}"><a class="button filled" href="${base}/market">继续发现好物<u:icon name="arrow_forward"/></a>
          </c:if>
        </section>
        <section class="panel">
          <div class="panel-heading">
            <h2>交易参与人</h2><u:icon name="person"/>
          </div>
          <div class="participants">
            <div class="participant"><span class="avatar ${buyer.color}">${buyer.initial}</span>
              <div><strong><c:out value="${buyer.name}"/></strong>
                <p>接过好物的人</p>
              </div><span class="tag neutral">买家${isBuyer ? ' · 我' : ''}</span>
            </div>
            <div class="participant"><span class="avatar ${seller.color}">${seller.initial}</span>
              <div><strong><c:out value="${seller.name}"/></strong>
                <p>分享闲置的人</p>
              </div><span class="tag neutral">卖家${isSeller ? ' · 我' : ''}</span>
            </div>
          </div>
        </section>
        <c:if test="${(isBuyer or isSeller) and canChatRead and canChatSend}"><a class="button outlined" href="${base}/conversations?order=${order.id}"><u:icon name="forum"/>联系${isBuyer ? '卖家' : '买家'}，沟通交接</a>
        </c:if>
        <div class="panel order-help"><u:icon name="help_outline"/><span>对交易流程有疑问？</span><a href="${base}/help">查看帮助</a>
        </div>
        <c:if test="${canCancel}"><button type="button" class="button text danger-text" data-open-dialog="cancel-dialog">${isBuyer ? '取消这笔交易' : order.status.step eq 0 ? '拒绝本次交易' : '取消这笔交易'}</button>
        </c:if>
      </aside>
    </div>
    <c:if test="${canAccept or canHandover or canConfirm}">
      <dialog class="dialog" id="action-dialog"><u:icon name="${canConfirm ? 'check_circle' : 'shopping_bag'}"/>
        <h2>${canAccept ? '确认接受这笔交易？' : canHandover ? (order.courier ? '填写本次发货信息' : '已经完成见面交接？') : '确认已收到这件好物？'}</h2>
        <p>${canAccept ? (order.courier ? '接单后，请按订单地址寄送，运费由卖家承担。' : '接单后，买卖双方进入见面交接阶段。') : canHandover ? '请在实际交付商品后确认，接下来由买家检查并确认完成。' : '确认后订单完成，商品将标记为已售出。'}</p>
        <form action="${base}/orders" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="${canAccept ? 'accept' : canHandover ? 'handover' : 'confirm'}"><input type="hidden" name="id" value="${order.id}"><input type="hidden" name="version" value="${order.rowVersion}"><input type="hidden" name="requestKey" value="${requestKey}">
          <c:if test="${canHandover and order.courier}">
            <c:choose>
              <c:when test="${not empty addresses}">
                <label class="field"><span>寄件地址</span>
                  <select name="senderAddressId" required aria-label="寄件地址">
                    <c:forEach items="${addresses}" var="address">
                      <option value="${address.id}"><c:out value="${address.recipient}"/> · <c:out value="${address.maskedPhone}"/> · <c:out value="${address.fullAddress}"/>
                      </option>
                    </c:forEach>
                  </select>
                </label>
              </c:when>
              <c:otherwise>
                <div class="notice warning">请先<a href="${base}/addresses?returnTo=%2Forders%3Fid%3D${order.id}">添加寄件地址</a>，再回来确认发货。</div>
              </c:otherwise>
            </c:choose>
            <label class="field"><span>快递公司</span><input name="carrier" maxlength="40" required placeholder="例如：顺丰速运">
            </label>
            <label class="field"><span>运单号</span><input name="tracking" minlength="6" maxlength="40" pattern="[A-Za-z0-9][A-Za-z0-9-]{5,39}" required placeholder="填写实际运单号">
            </label>
          </c:if>
          <div class="dialog-actions"><button type="button" class="button text" data-close-dialog>返回订单</button><button class="button filled" ${canHandover and order.courier and empty addresses ? 'disabled' : ''}>确认${canAccept ? '接单' : canHandover ? (order.courier ? '发货' : '交付') : '完成'}</button>
          </div>
        </form>
      </dialog>
    </c:if>
    <c:if test="${canCancel}">
      <dialog class="dialog" id="cancel-dialog">
        <h2>确定结束这笔交易？</h2>
        <p>取消后将保留过程记录，商品会按卖家当前交易资格恢复状态。</p>
        <form action="${base}/orders" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="cancel"><input type="hidden" name="id" value="${order.id}"><input type="hidden" name="version" value="${order.rowVersion}"><input type="hidden" name="requestKey" value="${requestKey}">
          <div class="dialog-actions"><button type="button" class="button text" data-close-dialog>继续交易</button><button class="button filled">确认取消</button>
          </div>
        </form>
      </dialog>
    </c:if>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
