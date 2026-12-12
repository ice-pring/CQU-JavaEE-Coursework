<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="地址管理"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <nav class="breadcrumb" aria-label="当前位置"><a href="${base}/account">个人中心</a><u:icon name="chevron_right"/><span>地址管理</span>
    </nav>
    <div class="page-heading">
      <div>
        <p class="eyebrow">YOUR ADDRESSES</p>
        <h1>让好物，准确抵达。</h1>
        <p>收件与寄件共用地址簿，每笔订单保留提交时的地址。</p>
      </div>
      <c:if test="${not empty addressReturnTo}"><a class="button tonal" href="${base}<c:out value='${addressReturnTo}'/>"><u:icon name="arrow_back"/>返回${fn:startsWith(addressReturnTo, '/orders') ? '订单' : '商品'}</a>
      </c:if>
    </div>
    <div class="campus-form-grid">
      <section>
        <h2>已保存的地址 <span class="muted">${fn:length(addresses)} / 20</span>
        </h2>
        <div class="address-grid">
          <c:forEach items="${addresses}" var="address">
            <article class="address-card"><strong><c:out value="${address.recipient}"/></strong> <span class="mono"><c:out value="${address.maskedPhone}"/></span>
              <c:if test="${address.preferred}"> <span class="tag success">默认</span>
              </c:if>
              <p><c:out value="${address.fullAddress}"/>
              </p>
              <div class="address-actions"><c:url var="editAddressLink" value="/addresses"><c:param name="edit" value="${address.id}"/><c:param name="returnTo" value="${addressReturnTo}"/></c:url><a class="button text compact" href="${editAddressLink}#address-form">编辑</a>
                <form method="post" action="${base}/addresses"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="delete"><input type="hidden" name="id" value="${address.id}"><input type="hidden" name="version" value="${address.version}"><button class="button text compact danger-text">删除</button>
                </form>
              </div>
            </article>
          </c:forEach>
          <c:if test="${empty addresses}">
            <div class="empty-state"><u:icon name="location_on"/>
              <h3>先保存一个常用地址</h3>
              <p>选择快递交易时，可以直接使用。</p>
            </div>
          </c:if>
        </div>
      </section>
      <section class="panel" id="address-form">
        <h2>${not empty editAddress or (addressForm and not empty param.id) ? '编辑地址' : '添加地址'}</h2>
        <c:if test="${not empty formError}">
          <div class="notice error" role="alert"><c:out value="${formError}"/>
          </div>
        </c:if>
        <form method="post" action="${base}/addresses"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="save"><input type="hidden" name="returnTo" value="<c:out value='${addressReturnTo}'/>"><input type="hidden" name="id" value="${addressForm ? param.id : editAddress.id}"><input type="hidden" name="version" value="${addressForm ? param.version : editAddress.version}">
          <label class="field"><span>收件人／寄件人</span><input name="recipient" maxlength="32" required autocomplete="name" value="<c:out value='${addressForm ? param.recipient : editAddress.recipient}'/>">
          </label>
          <label class="field"><span>手机号码</span><input name="phone" type="tel" maxlength="14" required autocomplete="tel" value="<c:out value='${addressForm ? param.phone : editAddress.phone}'/>">
          </label>
          <label class="field"><span>省、市、区县</span><input name="region" maxlength="100" required placeholder="例如：重庆市沙坪坝区" value="<c:out value='${addressForm ? param.region : editAddress.region}'/>">
          </label>
          <label class="field"><span>详细地址</span><input name="detail" maxlength="180" required placeholder="街道、门牌号或宿舍楼栋" value="<c:out value='${addressForm ? param.detail : editAddress.detail}'/>">
          </label>
          <label class="inline-check"><input type="checkbox" name="preferred" value="true" ${(addressForm ? param.preferred eq 'true' : editAddress.preferred) ? 'checked' : ''}>设为默认地址</label>
          <div class="dialog-actions">
            <c:if test="${not empty editAddress or addressForm}"><a class="button text" href="${base}/addresses">取消编辑</a>
            </c:if><button class="button filled">保存地址<u:icon name="check"/></button>
          </div>
        </form>
      </section>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
