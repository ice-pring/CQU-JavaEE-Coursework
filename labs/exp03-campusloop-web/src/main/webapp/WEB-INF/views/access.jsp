<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="授权诊断"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / ACCESS DIAGNOSTICS</p>
        <h1>查看当前授权的判定依据。</h1>
        <p>供管理员核对账号身份、有效能力与数据范围。</p>
      </div><span class="tag neutral">当前策略 v${access.revision}</span>
    </div>
    <div class="access-layout">
      <div>
        <section class="panel">
          <div class="panel-heading">
            <h2>账号已分配身份</h2><u:icon name="person"/>
          </div>
          <p class="muted">网页操作按当前账号分配自动生效。身份与授权调整在账号管理中处理。</p>
          <div class="role-badges">
            <c:forEach items="${access.roles}" var="role"><span class="chip"><c:out value="${role.label}"/></span>
            </c:forEach>
          </div><a class="button text compact" href="${base}/governance">返回账号与权限<u:icon name="arrow_forward"/></a>
        </section>
        <section class="panel access-permissions">
          <div class="panel-heading">
            <h2>当前有效能力</h2><span class="tag neutral">${fn:length(access.effectiveRoles)}个有效角色</span>
          </div>
          <div class="role-badges">
            <c:forEach items="${access.effectiveRoles}" var="role"><span class="chip"><c:out value="${role.label}"/></span>
            </c:forEach>
            <c:if test="${empty access.effectiveRoles}">
              <p class="muted">当前账号没有生效的身份分配。</p>
            </c:if>
          </div>
          <div class="capability-grid">
            <c:forEach items="${access.permissions}" var="permission">
              <div class="capability-item ${permission.allowed ? 'allowed' : ''}"><u:icon name="${permission.allowed ? 'check_circle' : 'lock'}"/><span>${permission.label}<small class="mono">${permission.code}</small></span><span>${permission.allowed ? '可进入' : '未授权'}</span>
              </div>
            </c:forEach>
          </div>
        </section>
        <section class="panel">
          <div class="panel-heading">
            <h2>范围来自哪里</h2><u:icon name="shield"/>
          </div>
          <p class="muted">同一权限的多条授权取并集。具体商品与订单还会核对归属、参与身份和当前阶段。</p>
          <div class="table-scroll"><table class="data-table"><thead><tr><th>提供角色</th><th>权限</th><th>数据范围</th></tr></thead><tbody>
            <c:forEach items="${access.grants}" var="grant"><tr><td class="mono">${grant.role()}</td><td>${grant.permissionLabel}</td><td>${grant.scopeLabel}</td></tr>
            </c:forEach></tbody></table>
          </div>
          <c:if test="${empty access.grants}">
            <p class="quiet-copy">当前没有生效的授权记录。</p>
          </c:if>
          <p class="scope-caption">被管理校区：<c:choose>
              <c:when test="${empty access.campuses}">尚未分配</c:when>
              <c:otherwise>
                <c:forEach items="${access.campuses}" var="campus" varStatus="loop">${loop.first ? '' : '、'}${campus}</c:forEach>
              </c:otherwise>
            </c:choose>
          </p>
        </section>
      </div>
      <aside class="panel access-proof">
        <div class="panel-heading">
          <h2>授权如何判定</h2><u:icon name="visibility"/>
        </div>
        <form action="${base}/access" method="get">
          <label class="field"><span>查看一项能力</span>
            <select aria-label="查看一项能力" name="permission" data-auto-submit>
              <c:forEach items="${permissionOptions}" var="permission">
                <option value="${permission.code}" ${permission.code eq access.selected.code ? 'selected' : ''}>${permission.label}</option>
              </c:forEach>
            </select>
          </label>
        </form><span class="tag ${access.allowed ? 'success' : 'pending'}">${access.allowed ? '入口授权通过' : '当前未授权'}</span>
        <ol class="decision-trace">
          <c:forEach items="${access.trace}" var="step">
            <li><c:out value="${step}"/>
            </li>
          </c:forEach>
        </ol>
        <p class="muted">对象详情和提交时，会继续核对对应目标的数据范围。</p><a class="button text" href="${base}/help">查看管理帮助<u:icon name="arrow_forward"/></a>
      </aside>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
