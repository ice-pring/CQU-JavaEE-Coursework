<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="审计记录"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / AUDIT</p>
        <h1>每次关键操作，都有依据。</h1>
        <p>在当前数据范围内查看操作者、目标、结果与当时的授权轨迹。</p>
      </div>
      <c:if test="${not auditDetail and capabilities['report:manage'] and capabilities['report:export']}"><c:url var="auditExportUrl" value="/exports"><c:param name="kind" value="AUDIT"/><c:param name="result" value="${auditResult}"/><c:param name="q" value="${auditQuery}"/></c:url><a class="button tonal" href="<c:out value='${auditExportUrl}'/>">导出摘要<u:icon name="download"/></a>
      </c:if>
      <c:if test="${capabilities['order:read']}"><a class="button outlined" href="${base}/transactions">查阅交易记录<u:icon name="arrow_forward"/></a>
      </c:if>
    </div>
    <c:choose>
      <c:when test="${auditDetail}">
        <c:forEach items="${audit.items}" var="entry">
          <section class="panel audit-detail">
            <div class="panel-heading">
              <h2>审计 #${entry.id}</h2><span class="tag ${entry.result eq 'SUCCESS' ? 'success' : entry.result eq 'DENIED' ? 'pending' : 'neutral'}">${entry.result eq 'SUCCESS' ? '成功' : entry.result eq 'DENIED' or entry.result eq 'REJECTED' ? '已拒绝' : '预演'}</span>
            </div>
            <p class="audit-summary"><c:out value="${entry.summary}"/>
            </p>
            <dl class="key-values"><dt>操作者</dt><dd><c:out value="${entry.actor}"/></dd><dt>动作</dt><dd class="mono">${entry.action}</dd><dt>目标</dt><dd class="mono">${entry.target}</dd><dt>策略版本</dt><dd>v${entry.revision}</dd><dt>时间</dt><dd>${entry.time}</dd><dt>请求关联</dt><dd class="mono">${entry.request}</dd>
            </dl>
            <h3>当次执行证据</h3><pre class="audit-evidence"><c:out value="${entry.evidence}"/></pre><a class="button tonal" href="${base}/audit"><u:icon name="arrow_back"/>返回审计列表</a>
          </section>
        </c:forEach>
      </c:when>
      <c:otherwise>
        <form class="list-toolbar" action="${base}/audit" method="get">
          <label class="toolbar-select"><span>执行结果</span>
            <select name="result" aria-label="执行结果" data-auto-submit>
              <option value="all">全部结果</option>
              <option value="SUCCESS" ${auditResult eq 'SUCCESS' ? 'selected' : ''}>成功</option>
              <option value="DENIED" ${auditResult eq 'DENIED' ? 'selected' : ''}>已拒绝</option>
              <option value="REJECTED" ${auditResult eq 'REJECTED' ? 'selected' : ''}>治理拒绝</option>
              <option value="PREVIEW" ${auditResult eq 'PREVIEW' ? 'selected' : ''}>预演</option>
            </select>
          </label>
          <label class="toolbar-search"><u:icon name="search"/><input name="q" aria-label="搜索审计摘要" maxlength="80" value="<c:out value='${auditQuery}'/>" placeholder="搜索动作或处理摘要">
          </label><button class="button tonal compact">筛选</button><span class="toolbar-count muted">${audit.total}条可见记录</span>
        </form>
        <section class="panel audit-list">
          <c:choose>
            <c:when test="${not empty audit.items}">
              <div class="table-scroll"><table class="data-table"><thead><tr><th>操作摘要</th><th>操作者</th><th>结果</th><th>策略</th><th>时间</th><th>证据</th></tr></thead><tbody>
                <c:forEach items="${audit.items}" var="entry"><tr><td><strong><c:out value="${entry.summary}"/></strong><small class="mono">${entry.action}</small></td><td><c:out value="${entry.actor}"/></td><td><span class="tag ${entry.result eq 'SUCCESS' ? 'success' : entry.result eq 'DENIED' ? 'pending' : 'neutral'}">${entry.result eq 'SUCCESS' ? '成功' : entry.result eq 'DENIED' or entry.result eq 'REJECTED' ? '已拒绝' : '预演'}</span></td><td class="mono">v${entry.revision}</td><td class="time-cell">${entry.time}</td><td><a class="button text compact" href="${base}/audit?id=${entry.id}">查看<u:icon name="chevron_right"/></a></td></tr>
                </c:forEach></tbody></table>
              </div>
            </c:when>
            <c:otherwise>
              <div class="quiet-state"><u:icon name="history"/>
                <h3>当前范围内暂无符合条件的记录</h3>
              </div>
            </c:otherwise>
          </c:choose>
        </section>
        <c:if test="${audit.pages gt 1}">
          <nav class="pagination" aria-label="审计分页">
            <c:if test="${audit.page gt 1}"><c:url var="previousAudit" value="/audit"><c:param name="result" value="${auditResult}"/><c:param name="q" value="${auditQuery}"/><c:param name="page" value="${audit.page - 1}"/></c:url><a class="button outlined compact" href="<c:out value='${previousAudit}'/>">上一页</a>
            </c:if><span>第${audit.page} / ${audit.pages}页</span>
            <c:if test="${audit.page lt audit.pages}"><c:url var="nextAudit" value="/audit"><c:param name="result" value="${auditResult}"/><c:param name="q" value="${auditQuery}"/><c:param name="page" value="${audit.page + 1}"/></c:url><a class="button outlined compact" href="<c:out value='${nextAudit}'/>">下一页</a>
            </c:if>
          </nav>
        </c:if>
      </c:otherwise>
    </c:choose>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
