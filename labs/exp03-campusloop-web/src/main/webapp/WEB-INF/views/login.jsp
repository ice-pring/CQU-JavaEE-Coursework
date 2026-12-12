<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="${register ? '激活校园账号' : staffLogin ? '工作账号登录' : '校园账号登录'}"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
    <link rel="stylesheet" href="${base}/assets/auth-scene.css?v=5">
  </head>
  <body class="auth-experience">
    <div class="auth-atmosphere" aria-hidden="true"><canvas data-auth-fluid></canvas><div class="auth-grid"></div></div>
    <%@ include file="partials/header.jspf" %>
    <div class="auth-layout">
      <section class="auth-story">
        <p class="eyebrow">让闲置，重新出发。</p>
        <h1>一件好物，<br>连接下一段校园日常。</h1>
        <p>分享用过的喜欢，发现刚好的需要。<br>使用校园账号，加入属于同学的好物循环。</p>
        <div class="auth-orbit" aria-hidden="true"><div class="auth-orbit-stage">
          <svg class="auth-orbit-svg" viewBox="0 0 420 300" xmlns="http://www.w3.org/2000/svg">
            <defs>
              <path id="auth-track-one" d="M-170,0 A170,74 0 1 1 170,0 A170,74 0 1 1 -170,0" pathLength="1000"/>
              <path id="auth-track-two" d="M164,0 A164,83 0 1 0 -164,0 A164,83 0 1 0 164,0" pathLength="1000"/>
              <filter id="auth-point-glow" x="-150%" y="-150%" width="400%" height="400%"><feGaussianBlur stdDeviation="3"/></filter>
            </defs>
            <g transform="translate(210 150) rotate(-20)">
              <use class="auth-orbit-line" href="#auth-track-one"/>
              <use class="auth-orbit-trail auth-orbit-trail-one" href="#auth-track-one"/>
              <g><circle class="auth-orbit-point-halo" r="7" filter="url(#auth-point-glow)"/><circle class="auth-orbit-point" r="3.2"/><animateMotion dur="14s" repeatCount="indefinite"><mpath href="#auth-track-one"/></animateMotion></g>
            </g>
            <g transform="translate(210 150) rotate(23)">
              <use class="auth-orbit-line auth-orbit-line-two" href="#auth-track-two"/>
              <use class="auth-orbit-trail auth-orbit-trail-two" href="#auth-track-two"/>
              <g><circle class="auth-orbit-point-halo" r="6" filter="url(#auth-point-glow)"/><circle class="auth-orbit-point auth-orbit-point-two" r="2.6"/><animateMotion dur="19s" repeatCount="indefinite"><mpath href="#auth-track-two"/></animateMotion></g>
            </g>
            <g class="auth-box-float"><image href="${base}/assets/brand.svg" x="137" y="77" width="146" height="146"/></g>
            <g transform="translate(50 112) rotate(10)"><g class="auth-orbit-icon auth-orbit-headphones"><rect x="-23" y="-23" width="46" height="46" rx="15"/><use href="${base}/assets/icons/symbols.svg?v=3#headphones" x="-13" y="-13" width="26" height="26"/></g></g>
            <g transform="translate(350 55) rotate(-12)"><g class="auth-orbit-icon auth-orbit-book"><rect x="-23" y="-23" width="46" height="46" rx="15"/><use href="${base}/assets/icons/symbols.svg?v=3#menu_book" x="-13" y="-13" width="26" height="26"/></g></g>
            <g transform="translate(349 247) rotate(12)"><g class="auth-orbit-icon auth-orbit-camera"><rect x="-23" y="-23" width="46" height="46" rx="15"/><use href="${base}/assets/icons/symbols.svg?v=3#photo_camera" x="-13" y="-13" width="26" height="26"/></g></g>
          </svg>
        </div>
        </div>
      </section>
      <c:url var="studentLoginUrl" value="/login"><c:if test="${not empty param.returnTo}"><c:param name="returnTo" value="${param.returnTo}"/></c:if></c:url>
      <c:url var="staffLoginUrl" value="/staff-login"><c:if test="${not empty param.returnTo}"><c:param name="returnTo" value="${param.returnTo}"/></c:if></c:url>
      <c:url var="activationUrl" value="/register"><c:if test="${not empty param.returnTo}"><c:param name="returnTo" value="${param.returnTo}"/></c:if></c:url>
      <section class="auth-card" data-auth-panel data-auth-base="${base}" aria-labelledby="auth-panel-title">
        <div class="auth-portal"><a class="${not staffLogin ? 'active' : ''}" href="<c:out value='${studentLoginUrl}'/>" data-auth-panel-link ${not staffLogin ? 'aria-current="true"' : ''}>校园用户</a><a class="${staffLogin ? 'active' : ''}" href="<c:out value='${staffLoginUrl}'/>" data-auth-panel-link ${staffLogin ? 'aria-current="true"' : ''}>工作账号</a>
        </div>
        <h2 id="auth-panel-title" tabindex="-1">${register ? '激活你的校园账号' : staffLogin ? '进入工作台' : '欢迎回来，同学'}</h2>
        <p class="muted">${register ? '使用名单中的学号与一次性激活凭据，设置登录密码。' : staffLogin ? '审核员与管理员使用专用账号登录。' : '用学号登录，发现每个校区的闲置好物。'}</p>
        <div class="notice error spaced auth-feedback" data-auth-feedback data-error-field="<c:out value='${formErrorField}'/>" role="alert" tabindex="-1" ${empty formError ? 'hidden' : ''}><u:icon name="info"/><span data-auth-feedback-text><c:out value="${formError}"/></span></div>
        <form action="${base}/auth" method="post" data-auth-form data-auth-main><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="${register ? 'register' : 'login'}"><input type="hidden" name="portal" value="${staffLogin ? 'staff' : 'student'}"><input type="hidden" name="returnTo" value="<c:out value='${empty param.returnTo ? "/market" : param.returnTo}'/>">
          <c:if test="${register}">
            <div class="field"><label for="auth-name">昵称</label><input id="auth-name" name="name" autocomplete="nickname" maxlength="20" required value="<c:out value='${param.name}'/>" aria-describedby="auth-name-error"><small class="auth-field-error" id="auth-name-error" hidden></small>
            </div>
          </c:if>
          <div class="field"><label for="auth-username">${staffLogin ? '工作账号' : '学号'}</label><input id="auth-username" name="username" autocomplete="username" maxlength="${staffLogin ? 24 : 20}" inputmode="${staffLogin ? 'text' : 'numeric'}" ${staffLogin ? '' : 'pattern="[0-9]{8,20}"'} required value="<c:out value='${param.username}'/>" placeholder="${staffLogin ? '输入专用工作账号' : '输入你的学号'}" aria-describedby="auth-username-error"><small class="auth-field-error" id="auth-username-error" hidden></small>
          </div>
          <c:if test="${register}">
            <div class="field"><label for="auth-credential">一次性激活凭据</label><input id="auth-credential" name="credential" maxlength="80" required autocomplete="off" placeholder="填写学校发放的激活凭据" aria-describedby="auth-credential-help auth-credential-error"><small id="auth-credential-help">课堂版本以模拟在籍名单验证校园身份。</small><small class="auth-field-error" id="auth-credential-error" hidden></small>
            </div>
          </c:if>
          <div class="field auth-password-field">
            <div class="auth-password-caption"><label for="auth-password">密码</label><span class="auth-caps-lock" id="auth-caps-lock" role="status" hidden><u:icon name="keyboard_capslock"/>CapsLock已开启</span></div>
            <div class="auth-password-control"><input id="auth-password" type="password" name="password" autocomplete="${register ? 'new-password' : 'current-password'}" minlength="${register ? 8 : 1}" maxlength="72" required placeholder="${register ? '8—72个字符' : '输入你的密码'}" aria-describedby="auth-caps-lock auth-password-error"><button class="auth-password-toggle" type="button" data-password-toggle aria-label="显示密码" aria-controls="auth-password" aria-pressed="false" hidden><span data-password-show><u:icon name="visibility"/></span><span data-password-hide hidden><u:icon name="visibility_off"/></span></button></div>
            <small class="auth-field-error" id="auth-password-error" hidden></small>
          </div>
          <button class="button filled full auth-submit" type="submit"><span data-auth-submit-label>${register ? '激活并进入' : staffLogin ? '登录工作台' : '登录'}</span><span class="auth-submit-arrow"><u:icon name="arrow_forward"/></span><span class="auth-submit-check" hidden><u:icon name="check"/></span><span class="auth-submit-spinner" aria-hidden="true" hidden></span></button>
          <span class="sr-only" data-auth-status role="status" aria-live="polite"></span>
        </form>
        <c:if test="${not staffLogin}">
          <p class="auth-switch">${register ? '已经激活？' : '第一次来？'} <a href="<c:out value='${register ? studentLoginUrl : activationUrl}'/>" data-auth-panel-link>${register ? '学号登录' : '激活校园账号'}</a>
          </p>
        </c:if>
        <c:if test="${demoMode and not register}">
          <div class="demo-logins">
            <p>演示快捷登录<span class="footer-dot">·</span>各账号口令为Demo123!</p>
            <div class="demo-login-grid"><c:set var="demoUsers" value="${fn:split('suqing,linran,review,admin', ',')}"/><c:set var="demoNames" value="${fn:split('苏晴,林然,审核员,管理员', ',')}"/><c:set var="demoDescriptions" value="${fn:split('20240001,20240002,独立审核工作台,平台管理控制台', ',')}"/>
              <c:forEach items="${demoUsers}" var="username" varStatus="loop">
                <form action="${base}/auth" method="post" data-auth-form><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="demo"><input type="hidden" name="username" value="${username}"><input type="hidden" name="returnTo" value="<c:out value='${empty param.returnTo ? "/market" : param.returnTo}'/>"><button type="submit"><span class="avatar ${loop.index eq 1 ? 'peach' : loop.index eq 2 ? 'blue' : 'mint'}">${fn:substring(demoNames[loop.index], 0, 1)}</span><span><strong>${demoNames[loop.index]}</strong><small data-auth-submit-label>${demoDescriptions[loop.index]}</small></span><span class="auth-submit-spinner" aria-hidden="true" hidden></span></button>
                </form>
              </c:forEach>
            </div>
          </div>
        </c:if>
        <c:if test="${demoMode and register}">
          <p class="notice spaced">体验激活：学号20240005，凭据Campus-20240005；默认沙坪坝校区。</p>
        </c:if>
      </section>
    </div>
    <%@ include file="partials/footer.jspf" %>
    <script src="${base}/assets/auth-scene.js?v=1" defer></script>
    <script src="${base}/assets/auth-form.js?v=2" defer></script>
    <script src="${base}/assets/auth-panel.js?v=1" defer></script>
  </body>
</html>
