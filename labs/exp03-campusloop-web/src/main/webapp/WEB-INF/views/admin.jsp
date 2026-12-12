<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="平台管理控制台"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <section class="workspace-hero">
      <div>
        <p class="eyebrow">CAMPUS OPERATIONS</p>
        <h1>让每一次循环，安心发生。</h1>
        <p>维护校园准入、工作账号与平台运行，关键变更均留有记录。</p>
      </div><span class="workspace-seal"><u:icon name="shield"/></span>
    </section>
    <div class="admin-metrics"><a href="${base}/governance"><strong>${overview.students}</strong><span>已启用校园用户</span></a><a href="${base}/review"><strong>${overview.pending}</strong><span>待审核商品</span></a><a href="${base}/transactions"><strong>${overview.orders}</strong><span>进行中交易</span></a><a href="${base}/audit"><strong>${overview.audits}</strong><span>审计记录</span></a>
    </div>
    <c:if test="${not empty issuedCredential}">
      <div class="notice spaced" role="status"><u:icon name="shield"/><span>请保存并单独交付激活凭据：<code><c:out value="${issuedCredential}"/></code>。离开本次页面后凭据隐藏。</span>
      </div>
    </c:if>
    <div class="campus-form-grid">
      <section class="panel">
        <div class="panel-heading">
          <h2>录入在籍学生</h2><span class="tag neutral">校园准入</span>
        </div>
        <p class="muted">课堂版本使用模拟在籍名单。激活后，学号绑定唯一校园账号。</p>
        <form method="post" action="${base}/admin"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="roster">
          <label class="field"><span>学号</span><input name="studentNo" pattern="[0-9]{8,20}" maxlength="20" required inputmode="numeric">
          </label>
          <div class="field-row">
            <label class="field"><span>姓名</span><input name="name" maxlength="32" required>
            </label>
            <label class="field"><span>所在校区</span>
              <select name="campus">
                <c:forEach items="${campusOptions}" var="campus">
                  <option><c:out value="${campus}"/>
                  </option>
                </c:forEach>
              </select>
            </label>
          </div><button class="button filled">录入并生成激活凭据<u:icon name="arrow_forward"/></button>
        </form>
      </section>
      <section class="panel">
        <div class="panel-heading">
          <h2>开通工作账号</h2><span class="tag neutral">专用身份</span>
        </div>
        <p class="muted">审核员负责内容审核，管理员负责准入、权限与运行管理。</p>
        <form method="post" action="${base}/admin"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="staff">
          <label class="field"><span>工作账号</span><input name="username" pattern="[a-z][a-z0-9_]{2,23}" maxlength="24" required autocomplete="off" placeholder="例如review_02">
          </label>
          <div class="field-row">
            <label class="field"><span>姓名</span><input name="name" maxlength="20" required>
            </label>
            <label class="field"><span>身份</span>
              <select name="kind">
                <option value="REVIEWER">审核员</option>
                <option value="ADMIN">管理员</option>
              </select>
            </label>
          </div>
          <label class="field"><span>初始密码</span><input name="password" type="password" minlength="8" maxlength="72" autocomplete="new-password" required>
          </label><button class="button tonal">开通工作账号<u:icon name="arrow_forward"/></button>
        </form>
      </section>
    </div>
    <section class="panel spaced">
      <div class="panel-heading">
        <h2>校园名单</h2><span class="muted">最近100条 · 按学号排序</span>
      </div>
      <div class="table-scroll"><table class="data-table"><thead><tr><th>学号</th><th>姓名</th><th>校区</th><th>激活状态</th></tr></thead><tbody>
        <c:forEach items="${roster}" var="student"><tr><td class="mono"><c:out value="${student.number}"/></td><td><c:out value="${student.name}"/></td><td><c:out value="${student.campus}"/></td><td><span class="tag ${student.activated ? 'success' : 'neutral'}">${student.activated ? '已激活' : '待激活'}</span></td></tr>
        </c:forEach>
        <c:if test="${empty roster}"><tr><td colspan="4">录入在籍学生后，可在这里查看激活进度。</td></tr>
        </c:if></tbody></table>
      </div>
    </section>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
