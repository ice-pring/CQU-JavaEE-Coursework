<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="资料设置"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / PROFILE</p>
        <h1>让大家认识你。</h1>
        <p>认真分享好物，也从一份清楚的个人资料开始。</p>
      </div><a class="button text" href="${base}/account"><u:icon name="arrow_back"/>返回个人中心</a>
    </div>
    <div class="settings-layout">
      <form class="panel form-panel settings-form" action="${base}/settings" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="version" value="${profileVersion}">
        <c:if test="${not empty formError}">
          <div class="notice error form-error" role="alert"><u:icon name="info"/><span><c:out value="${formError}"/></span>
          </div>
        </c:if>
        <h2>基本资料</h2>
        <p class="form-top-note">昵称、校区和简介将展示在你的卖家主页。</p>
        <div class="field-row">
          <label class="field"><span>昵称</span><input name="name" maxlength="20" required value="<c:out value='${form.name}'/>">
          </label>
          <label class="field"><span>所在校区</span>
            <select name="campus" aria-label="所在校区">
              <option ${form.campus eq '虎溪校区' ? 'selected' : ''}>虎溪校区</option>
              <option ${form.campus eq '沙坪坝校区' ? 'selected' : ''}>沙坪坝校区</option>
            </select>
          </label>
        </div>
        <fieldset class="avatar-colors"><legend>头像配色</legend>
        <label><input type="radio" name="color" value="mint" ${form.color eq 'mint' ? 'checked' : ''} required><span class="avatar mint">${actor.initial}</span><span>青绿</span>
        </label>
        <label><input type="radio" name="color" value="blue" ${form.color eq 'blue' ? 'checked' : ''}><span class="avatar blue">${actor.initial}</span><span>雾蓝</span>
        </label>
        <label><input type="radio" name="color" value="peach" ${form.color eq 'peach' ? 'checked' : ''}><span class="avatar peach">${actor.initial}</span><span>浅杏</span>
        </label>
        <label><input type="radio" name="color" value="lavender" ${form.color eq 'lavender' ? 'checked' : ''}><span class="avatar lavender">${actor.initial}</span><span>淡紫</span>
        </label></fieldset>
        <label class="field"><span>个人简介</span><textarea name="bio" maxlength="200" rows="4" placeholder="分享一点关于你和闲置好物的故事。"><c:out value="${form.bio}"/></textarea><small>最多200字，请保护好个人联系方式与隐私。</small>
        </label>
        <div class="form-bottom"><a class="button text" href="${base}/account">返回</a><button class="button filled"><u:icon name="check"/>保存资料</button>
        </div>
      </form>
      <aside class="panel settings-note"><span class="avatar profile-avatar ${form.color}">${actor.initial}</span>
        <h2><c:out value="${form.name}"/>
        </h2>
        <p>${form.campus}</p>
        <div class="settings-account"><small>登录账号</small><strong class="mono"><c:out value="${actor.username}"/></strong>
        </div>
        <p class="muted">真实的商品信息、守约的交接和成交后的评价，共同组成你的校园交易足迹。</p><a class="button text compact" href="${base}/seller?id=${actor.id}">查看公开主页<u:icon name="arrow_outward"/></a>
      </aside>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
