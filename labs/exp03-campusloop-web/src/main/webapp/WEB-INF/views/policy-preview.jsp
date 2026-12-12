<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="权限变更预演"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <nav class="breadcrumb" aria-label="当前位置"><a href="${base}/governance">权限治理</a><u:icon name="chevron_right"/><span>变更预演</span>
    </nav>
    <section class="preview-heading">
      <div>
        <p class="eyebrow">BEFORE YOU APPLY</p>
        <h1>先看影响，再让变更生效。</h1>
        <p><c:out value="${preview.summary}"/>
        </p>
      </div><span class="tag neutral">基线策略 v${preview.revision}</span>
    </section>
    <div class="preview-stats">
      <div class="preview-stat"><u:icon name="person"/><strong>${preview.affectedUsers}</strong><span>能力变化的账号</span>
      </div>
      <div class="preview-stat gain"><u:icon name="add"/><strong>${preview.gained}</strong><span>新增允许项</span>
      </div>
      <div class="preview-stat loss"><u:icon name="lock"/><strong>${preview.lost}</strong><span>收回允许项</span>
      </div>
      <div class="preview-stat"><u:icon name="inventory_2"/><strong>${preview.changedListings}</strong><span>联动状态变化商品</span>
      </div>
    </div>
    <div class="notice preview-note"><u:icon name="info"/>
      <div><strong>已完成${preview.comparisons}项完整比较，${preview.committed ? '此预演已提交' : '预演尚未发布变更'}</strong>
        <p>按策略差异选择相关账号与权限，对相关现有目标完整判定；以各账号全部已分配角色为基线。实际会话可选择更小的激活子集。预演有效至${preview.expiresLabel}，提交时复核当前权限、策略版本与约束。</p>
      </div>
    </div>
    <section class="panel">
      <div class="panel-heading">
        <h2>哪些能力发生变化</h2><span class="tag neutral">${preview.changedCount}项变化</span>
      </div>
      <c:choose>
        <c:when test="${not empty preview.examples}">
          <div class="table-scroll"><table class="data-table impact-table"><thead><tr><th>账号</th><th>能力</th><th>对应目标</th><th>变更前</th><th>变更后</th></tr></thead><tbody>
            <c:forEach items="${preview.examples}" var="row"><tr><td><c:out value="${row.userName}"/><small class="muted">#${row.userId}</small></td><td>${row.permissionLabel}</td><td><c:out value="${row.target}"/></td><td><span class="tag ${row.before ? 'success' : 'neutral'}">${row.before ? '允许' : '拒绝'}</span></td><td><span class="tag ${row.after ? 'success' : 'pending'}">${row.after ? '允许' : '拒绝'}</span></td></tr>
            </c:forEach></tbody></table>
          </div>
          <c:if test="${preview.changedCount gt 60}">
            <p class="scope-caption">本页列出前60项，完整变化已保存到预演审计证据。</p>
          </c:if>
        </c:when>
        <c:otherwise>
          <div class="quiet-state compact-state"><u:icon name="task_alt"/>
            <h3>现有目标的允许结果保持一致</h3>
            <p>角色名称、继承表达或业务限制的调整，仍会随本次提交保存。</p>
          </div>
        </c:otherwise>
      </c:choose>
    </section>
    <details class="panel policy-diff"><summary>展开完整策略前后对照<u:icon name="expand_more"/></summary>
    <div class="policy-diff-columns">
      <section>
        <h3>变更前</h3><pre><c:out value="${preview.beforeEvidence}"/></pre>
      </section>
      <section>
        <h3>变更后</h3><pre><c:out value="${preview.afterEvidence}"/></pre>
      </section>
    </div></details>
    <c:if test="${previewStale}">
      <div class="notice warning spaced"><u:icon name="info"/><span>当前策略已变化，请返回治理页面重新预演。</span>
      </div>
    </c:if>
    <c:if test="${preview.committed}">
      <div class="notice spaced"><u:icon name="check_circle"/><span>本预演已提交为策略v${preview.committedRevision}，可返回治理页面查看当前策略。</span>
      </div>
    </c:if>
    <div class="preview-commit">
      <div><strong>确认这就是本次要生效的变更</strong>
        <p>提交、成功审计与策略版本更新在同一事务中完成。</p>
      </div><a class="button outlined" href="${base}/governance">返回调整</a>
      <form action="${base}/policy-preview" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="commit"><input type="hidden" name="token" value="${preview.token}"><button class="button filled" ${previewStale or preview.committed ? 'disabled' : ''}>${preview.committed ? '已提交' : '确认提交变更'}<u:icon name="check"/></button>
      </form>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
