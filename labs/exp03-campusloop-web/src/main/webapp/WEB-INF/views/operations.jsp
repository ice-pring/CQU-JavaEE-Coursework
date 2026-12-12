<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="运行中心"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / OPERATIONS</p>
        <h1>运行有序，结果可查。</h1>
        <p>跟进通知派生、到期预订与数据一致性，让每一步都有后续。</p>
      </div>
      <span class="tag ${operations.running ? 'success' : 'neutral'}"><u:icon name="${operations.running ? 'check_circle' : 'info'}"/>${operations.running ? '维护器运行中' : '维护器已停止'}</span>
    </div>
    <div class="preview-stats operations-stats">
      <div class="preview-stat"><u:icon name="notifications"/><strong>${operations.pending}</strong><span>待送达投影</span><small>包含等待重试的项目</small>
      </div>
      <div class="preview-stat ${operations.retry gt 0 ? 'loss' : ''}"><u:icon name="refresh"/><strong>${operations.retry}</strong><span>等待重试</span><small>保留原事件与收件人</small>
      </div>
      <div class="preview-stat ${operations.overdue gt 0 ? 'loss' : ''}"><u:icon name="schedule"/><strong>${operations.overdue}</strong><span>到期预订待回收</span><small>累计${operations.closed}笔已超时关闭</small>
      </div>
      <div class="preview-stat gain"><u:icon name="check_circle"/><strong>${operations.delivered}</strong><span>已送达投影</span><small>收件记录按事件去重</small>
      </div>
    </div>
    <section class="panel maintenance-summary">
      <div><span class="runtime-indicator ${operations.running ? 'running' : ''}"></span>
        <div>
          <h2>每2秒，继续处理已提交的工作</h2>
          <p class="muted">
            <c:choose>
              <c:when test="${not empty operations.pulse}">最近一轮${operations.pulse.time} · 超时关闭${operations.pulse.expired}笔 · 派生${operations.pulse.delivered}项 · 待重试${operations.pulse.failures}项</c:when>
              <c:otherwise>维护器正在准备首个处理周期。</c:otherwise>
            </c:choose>
          </p>
        </div>
      </div>
      <div class="operation-actions"><a class="button outlined compact" href="${base}/operations">刷新状态<u:icon name="refresh"/></a>
        <c:if test="${capabilities['system:operate']}">
          <form action="${base}/operations" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="maintain"><button class="button tonal compact">执行一次维护<u:icon name="arrow_forward"/></button>
          </form>
        </c:if>
      </div>
    </section>
    <c:if test="${not empty operations.pulse.error}">
      <div class="notice warning spaced"><u:icon name="info"/><span><c:out value="${operations.pulse.error}"/></span>
      </div>
    </c:if>
    <section class="panel notification-queue">
      <div class="panel-heading">
        <div>
          <p class="eyebrow">DURABLE NOTIFICATIONS</p>
          <h2>通知派生记录</h2>
        </div><span class="tag neutral">${operations.total}项符合筛选</span>
      </div>
      <form class="list-toolbar" action="${base}/operations" method="get">
        <label class="toolbar-select"><span>派生状态</span>
          <select name="state" aria-label="派生状态" data-auto-submit>
            <option value="all">全部项目</option>
            <option value="pending" ${projectionState eq 'pending' ? 'selected' : ''}>待派生</option>
            <option value="retry" ${projectionState eq 'retry' ? 'selected' : ''}>等待重试</option>
            <option value="delivered" ${projectionState eq 'delivered' ? 'selected' : ''}>已送达</option>
          </select>
        </label><span class="muted">交易提交时保存通知事件，派生过程可单独重试。</span>
      </form>
      <c:choose>
        <c:when test="${not empty operations.deliveries}">
          <div class="table-scroll"><table class="data-table delivery-table"><thead><tr><th>通知事件</th><th>收件人</th><th>派生状态</th><th>尝试次数</th><th>送达／重试时间</th>
            <c:if test="${capabilities['system:operate']}"><th>操作</th>
            </c:if></tr></thead><tbody>
            <c:forEach items="${operations.deliveries}" var="entry"><tr><td><strong><c:out value="${entry.title}"/></strong><small class="mono">#${entry.id} · ${entry.source} · ${entry.observer}</small><details class="notification-content"><summary>查看通知内容</summary>
              <p><c:out value="${entry.body}"/>
              </p></details></td><td>${entry.recipients}人</td><td><span class="tag ${entry.state eq 'delivered' ? 'success' : entry.state eq 'retry' ? 'pending' : 'neutral'}">${entry.state eq 'delivered' ? '已送达' : entry.state eq 'retry' ? '等待重试' : '待派生'}</span>
              <c:if test="${not empty entry.error}"><small class="delivery-error"><c:out value="${entry.error}"/></small>
              </c:if></td><td class="mono">${entry.attempts}</td><td class="time-cell">${entry.time}</td>
              <c:if test="${capabilities['system:operate']}"><td>
                <form action="${base}/operations" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="replay"><input type="hidden" name="event" value="${entry.id}"><button class="button text compact" aria-label="重放通知事件${entry.id}">重放<u:icon name="refresh"/></button>
                </form></td>
              </c:if></tr>
            </c:forEach>
            </tbody></table>
          </div>
        </c:when>
        <c:otherwise>
          <div class="quiet-state"><u:icon name="notifications"/>
            <h3>当前筛选下暂无通知事件</h3>
            <p>新的交易、审核和评价会在这里留下派生进度。</p>
          </div>
        </c:otherwise>
      </c:choose>
      <c:if test="${operations.pages gt 1}">
        <nav class="pagination" aria-label="通知事件分页">
          <c:if test="${operations.page gt 1}"><a class="button outlined compact" href="${base}/operations?state=${projectionState}&page=${operations.page - 1}">上一页</a>
          </c:if><span>第${operations.page} / ${operations.pages}页</span>
          <c:if test="${operations.page lt operations.pages}"><a class="button outlined compact" href="${base}/operations?state=${projectionState}&page=${operations.page + 1}">下一页</a>
          </c:if>
        </nav>
      </c:if>
    </section>
    <section class="panel consistency-panel" id="checks">
      <div class="panel-heading">
        <div>
          <p class="eyebrow">CHECK THE INVARIANTS</p>
          <h2>从数据关系，核验业务结果</h2>
        </div>
        <form action="${base}/operations" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="check"><button class="button filled compact">检查一致性<u:icon name="task_alt"/></button>
        </form>
      </div>
      <c:choose>
        <c:when test="${not empty operations.check}">
          <div class="check-overview">
            <div><strong>${operations.check.total}</strong><span>项检查</span>
            </div>
            <div class="${operations.check.errors gt 0 ? 'has-issue' : ''}"><strong>${operations.check.errors}</strong><span>项数据异常</span>
            </div>
            <div><strong>${operations.check.warnings}</strong><span>项待维护提示</span>
            </div>
            <p class="muted">${operations.check.time} · <c:out value="${operations.check.actor}"/> · 结果对应本次检查快照</p>
          </div>
          <c:forEach items="${operations.check.groups}" var="group"><details class="check-group" open><summary><strong>${group.label}</strong><span class="muted">${fn:length(group.findings)}项<u:icon name="expand_more"/></span></summary>
            <ul class="check-findings">
              <c:forEach items="${group.findings}" var="finding">
                <li><u:icon name="${finding.severity eq 'OK' ? 'check_circle' : 'info'}"/>
                  <div><strong>${finding.label}</strong>
                    <p><c:out value="${finding.explanation}"/>
                    </p>
                    <c:if test="${not empty finding.samples}"><small>样例：<c:out value="${finding.samples}"/></small>
                    </c:if>
                  </div><span class="tag ${finding.severity eq 'OK' ? 'success' : 'pending'}">${finding.severity eq 'OK' ? '通过' : finding.severity eq 'WARNING' ? '待维护' : '异常'}${finding.affected gt 0 ? ' · ' : ''}${finding.affected gt 0 ? finding.affected : ''}</span>
                </li>
              </c:forEach>
            </ul></details>
          </c:forEach>
          <form class="check-history" action="${base}/operations" method="get">
            <label class="field"><span>回看检查记录</span>
              <select name="run" aria-label="回看检查记录" data-auto-submit>
                <c:forEach items="${operations.history}" var="entry">
                  <option value="${entry.id}" ${entry.id eq operations.check.id ? 'selected' : ''}>#${entry.id} · ${entry.time} · ${entry.errors}项异常／${entry.warnings}项待维护</option>
                </c:forEach>
              </select>
            </label>
          </form>
        </c:when>
        <c:otherwise>
          <div class="quiet-state"><u:icon name="verified"/>
            <h3>给当前数据做一次完整核验</h3>
            <p>沿交易资源、内容与账号、事件与维护、导出任务与文件、校园与履约、商品咨询六组关系检查23项规则，逐项保存结果。</p>
          </div>
        </c:otherwise>
      </c:choose>
    </section>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
