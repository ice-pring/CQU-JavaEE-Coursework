<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="审阅商品信息"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <nav class="breadcrumb" aria-label="当前位置"><a href="${base}/review">商品审核</a><u:icon name="chevron_right"/><span>审阅商品信息</span>
    </nav>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / CONTENT REVIEW</p>
        <h1>把关信息，促成安心交接。</h1>
        <p>核对照片、商品说明与瑕疵声明，再给出具体的处理意见。</p>
      </div><span class="tag ${listing.status eq 'PENDING_REVIEW' ? 'pending' : 'neutral'}">${listing.statusLabel} · 第${listing.contentVersion}版</span>
    </div>
    <div class="review-layout">
      <div class="review-content">
        <section class="panel review-product"><c:set var="galleryTitle" value="${listing.title} · 审核图片"/><c:set var="galleryCompact" value="false"/><%@ include file="partials/gallery.jspf" %>
          <div class="panel-heading">
            <h2><c:out value="${listing.title}"/>
            </h2><span class="price"><small>¥</small>${listing.price}</span>
          </div>
          <p class="muted"><c:out value="${listing.sellerName}"/><span class="footer-dot">·</span>${listing.categoryLabel}<span class="footer-dot">·</span>${listing.condition}</p>
          <dl class="key-values"><c:if test="${not empty listing.model}"><dt>品牌与型号</dt><dd><c:out value="${listing.model}"/></dd></c:if><dt>交接地点</dt><dd>${listing.campus} · <c:out value="${listing.pickupPoint}"/></dd><dt>发布说明</dt><dd class="description"><c:out value="${listing.description}"/></dd><dt>已知瑕疵</dt><dd><c:out value="${empty listing.defects ? '卖家未声明已知瑕疵' : listing.defects}"/></dd>
          </dl>
        </section><%@ include file="partials/listing-history.jspf" %>
      </div>
      <aside>
        <section class="panel review-decision">
          <div class="panel-heading">
            <h2>本次处理</h2><u:icon name="task_alt"/>
          </div>
          <c:if test="${not empty formError}">
            <div class="notice error form-error" role="alert"><u:icon name="info"/><span><c:out value="${formError}"/></span>
            </div>
          </c:if>
          <c:choose>
            <c:when test="${listing.status eq 'PENDING_REVIEW' and canReviewThis}">
              <form action="${base}/review" method="post" data-review-form><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="id" value="${listing.id}"><input type="hidden" name="version" value="${listing.rowVersion}"><input type="hidden" name="contentVersion" value="${listing.contentVersion}">
                <fieldset class="review-options"><legend>审核结果</legend>
                <label><input type="radio" name="decision" value="approve" ${param.decision ne 'reject' ? 'checked' : ''}><span><strong>通过审核</strong><small>信息完整，允许在集市展示</small></span>
                </label>
                <label><input type="radio" name="decision" value="reject" ${param.decision eq 'reject' ? 'checked' : ''}><span><strong>退回修改</strong><small>请写明需要补充或纠正的地方</small></span>
                </label></fieldset>
                <label class="field"><span>处理说明</span><textarea name="reason" maxlength="500" rows="5" placeholder="如需退回，请给出具体、可执行的修改建议。"><c:out value="${param.reason}"/></textarea><small data-review-hint>通过可补充说明；退回时须填写修改建议。</small>
                </label><button class="button filled full-width">保存处理结果<u:icon name="check"/></button>
              </form>
            </c:when>
            <c:when test="${listing.sellerId eq actor.id}">
              <div class="notice"><u:icon name="info"/><span>本人发布的商品交由另一位审核员处理。</span>
              </div>
            </c:when>
            <c:otherwise>
              <div class="notice"><u:icon name="task_alt"/><span>${listing.status eq 'PENDING_REVIEW' ? '当前角色可查阅，处理需具备对应审核授权。' : '这件商品已处理，记录保留在左侧。'}</span>
              </div>
            </c:otherwise>
          </c:choose>
          <a class="button text full-width" href="${base}/review"><u:icon name="arrow_back"/>返回待审核列表</a>
        </section>
      </aside>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
