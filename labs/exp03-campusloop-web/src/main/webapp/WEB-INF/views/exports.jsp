<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="导出任务"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body data-base="${base}"><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / MY EXPORTS</p>
        <h1>把需要的记录，妥善带走。</h1>
        <p>按当前授权筛选记录，在后台生成；每份结果附带可核验的凭据。</p>
      </div><span class="tag ${exports.occupied eq 10 ? 'pending' : 'neutral'}">可新建${10 - exports.occupied}份任务</span>
    </div>
    <c:if test="${not empty formError}">
      <div class="notice error form-error" role="alert"><u:icon name="info"/><span><c:out value="${formError}"/></span>
      </div>
    </c:if>
    <c:if test="${not empty exports.selected}"><c:set var="job" value="${exports.selected}"/>
      <section class="panel export-detail" ${not job.terminal ? 'data-live-export' : ''} data-job-id="${job.id}" data-job-status="${job.status}">
        <div class="panel-heading">
          <div>
            <p class="eyebrow">EXPORT #${job.id}</p>
            <h2>${job.label}</h2>
          </div><span class="tag ${job.status eq 'SUCCEEDED' ? 'success' : job.status eq 'FAILED' or job.status eq 'CORRUPT' or job.status eq 'STALE' ? 'pending' : 'neutral'}" data-job-status-label>${job.statusLabel}</span>
        </div>
        <div class="export-progress"><progress max="100" value="${job.percent}" aria-label="导出进度" data-job-progress></progress>
          <div><strong data-job-count>${job.rows}/${job.totalRows}行</strong><span class="muted" data-job-poll-note>${job.terminal ? '执行结果已保存' : '按实际读取和写入进度更新'}</span>
          </div>
        </div>
        <div class="export-context">
          <div><span>固定读取范围</span><strong><c:out value="${job.scope}"/></strong>
          </div>
          <div><span>提交时身份</span><strong class="mono"><c:out value="${job.roles}"/></strong>
          </div>
          <div><span>源数据快照</span><strong>${job.sourceTime}</strong>
          </div>
          <div><span>创建／发布策略</span><strong class="mono">v${job.revision} / ${job.publishedRevisionLabel}</strong>
          </div>
        </div>
        <c:if test="${not empty job.message}">
          <div class="notice spaced"><u:icon name="info"/><span><c:out value="${job.message}"/></span>
          </div>
        </c:if>
        <c:if test="${not empty job.sha256}">
          <div class="export-receipt">
            <div><span>生成凭据</span><strong>${job.rows}行 · ${job.bytes}字节</strong><small>${job.finished}</small>
            </div>
            <div><span>SHA-256</span><code>${job.sha256}</code>
            </div>
          </div>
        </c:if>
        <div class="export-result-actions"><a class="button outlined compact" href="${base}/exports?id=${job.id}">刷新结果<u:icon name="refresh"/></a>
          <c:if test="${job.cancellable}">
            <form action="${base}/exports" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="cancel"><input type="hidden" name="id" value="${job.id}"><button class="button text compact">取消任务</button>
            </form>
          </c:if>
          <c:if test="${job.downloadable}"><a class="button filled" href="${base}/exports/download?id=${job.id}">下载CSV<u:icon name="download"/></a>
          </c:if>
          <c:if test="${not empty job.downloadReason}">
            <p class="muted"><c:out value="${job.downloadReason}"/>
            </p>
          </c:if>
        </div>
      </section>
    </c:if>
    <div class="export-workspace">
      <section class="panel export-create">
        <div class="panel-heading">
          <h2>创建一份导出</h2><u:icon name="description"/>
        </div>
        <c:choose>
          <c:when test="${not empty exports.kinds}">
            <form action="${base}/exports" method="post" data-export-form><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="create"><input type="hidden" name="requestKey" value="${requestKey}">
              <label class="field"><span>记录类型</span>
                <select name="kind" aria-label="导出类型" data-export-kind>
                  <c:forEach items="${exports.kinds}" var="kind">
                    <option value="${kind.code}" ${formValues.kind eq kind.code ? 'selected' : ''}>${kind.label}</option>
                  </c:forEach>
                </select>
              </label>
              <div data-export-trades>
                <label class="field"><span>交易视角</span>
                  <select name="side" aria-label="导出交易视角">
                    <option value="all">全部授权交易</option>
                    <option value="personal" ${formValues.side eq 'personal' ? 'selected' : ''}>本人买卖</option>
                    <option value="buying" ${formValues.side eq 'buying' ? 'selected' : ''}>我买入的</option>
                    <option value="selling" ${formValues.side eq 'selling' ? 'selected' : ''}>我卖出的</option>
                  </select>
                </label>
                <label class="field"><span>交易阶段</span>
                  <select name="status" aria-label="导出交易阶段">
                    <option value="all">全部阶段</option>
                    <option value="ongoing" ${formValues.state eq 'ongoing' ? 'selected' : ''}>进行中</option>
                    <option value="REQUESTED" ${formValues.state eq 'REQUESTED' ? 'selected' : ''}>等待接单</option>
                    <option value="WAITING_HANDOVER" ${formValues.state eq 'WAITING_HANDOVER' ? 'selected' : ''}>等待交接</option>
                    <option value="WAITING_CONFIRMATION" ${formValues.state eq 'WAITING_CONFIRMATION' ? 'selected' : ''}>等待确认</option>
                    <option value="COMPLETED" ${formValues.state eq 'COMPLETED' ? 'selected' : ''}>已完成</option>
                    <option value="CANCELLED" ${formValues.state eq 'CANCELLED' ? 'selected' : ''}>已取消</option>
                    <option value="EXPIRED" ${formValues.state eq 'EXPIRED' ? 'selected' : ''}>超时关闭</option>
                  </select>
                </label>
              </div>
              <div data-export-audit hidden>
                <label class="field"><span>审计结果</span>
                  <select name="result" aria-label="导出审计结果">
                    <option value="all">全部结果</option>
                    <option value="SUCCESS" ${formValues.result eq 'SUCCESS' ? 'selected' : ''}>成功</option>
                    <option value="DENIED" ${formValues.result eq 'DENIED' ? 'selected' : ''}>鉴权拒绝</option>
                    <option value="REJECTED" ${formValues.result eq 'REJECTED' ? 'selected' : ''}>治理拒绝</option>
                    <option value="PREVIEW" ${formValues.result eq 'PREVIEW' ? 'selected' : ''}>预演</option>
                  </select>
                </label>
              </div>
              <label class="field"><span>关键词</span><input name="q" aria-label="导出关键词" maxlength="80" value="<c:out value='${formValues.q}'/>" placeholder="按商品名称或审计摘要筛选">
              </label>
              <p class="export-form-note muted">CSV使用UTF-8，便于本地表格软件打开。单份最多20000行、16MiB。</p><button class="button filled full-width">在后台生成<u:icon name="arrow_forward"/></button>
            </form>
          </c:when>
          <c:otherwise>
            <div class="quiet-copy">
              <p>当前可查看本人任务记录。新建导出需要相应记录的读取权限，可联系管理员核对账号配置。</p>
            </div>
          </c:otherwise>
        </c:choose>
      </section>
      <section class="panel export-history">
        <div class="panel-heading">
          <div>
            <p class="eyebrow">YOUR RECORDS</p>
            <h2>任务记录</h2>
          </div><span class="tag neutral">${exports.total}份</span>
        </div>
        <c:choose>
          <c:when test="${not empty exports.items}">
            <div class="export-job-list">
              <c:forEach items="${exports.items}" var="entry">
                <article class="export-job-card ${not empty exports.selected and exports.selected.id eq entry.id ? 'selected' : ''}">
                  <div class="export-kind-icon"><u:icon name="description"/>
                  </div>
                  <div>
                    <h3><a href="${base}/exports?id=${entry.id}">${entry.label}<span class="mono">#${entry.id}</span></a>
                    </h3>
                    <p>${entry.created} · <c:out value="${entry.scope}"/>
                    </p><small>${entry.status eq 'SUCCEEDED' ? '已生成' : '已处理'}${entry.rows}行<c:if test="${not empty entry.keyword}"> · 关键词：<c:out value="${entry.keyword}"/>
                    </c:if></small>
                  </div><span class="tag ${entry.status eq 'SUCCEEDED' ? 'success' : entry.status eq 'FAILED' or entry.status eq 'CORRUPT' or entry.status eq 'STALE' ? 'pending' : 'neutral'}">${entry.statusLabel}</span><a class="icon-button" href="${base}/exports?id=${entry.id}" aria-label="查看导出任务${entry.id}"><u:icon name="chevron_right"/></a>
                </article>
              </c:forEach>
            </div>
            <c:if test="${exports.pages gt 1}">
              <nav class="pagination" aria-label="导出任务分页">
                <c:if test="${exports.page gt 1}"><a class="button outlined compact" href="${base}/exports?page=${exports.page - 1}">上一页</a>
                </c:if><span>第${exports.page} / ${exports.pages}页</span>
                <c:if test="${exports.page lt exports.pages}"><a class="button outlined compact" href="${base}/exports?page=${exports.page + 1}">下一页</a>
                </c:if>
              </nav>
            </c:if>
          </c:when>
          <c:otherwise>
            <div class="quiet-state"><u:icon name="description"/>
              <h3>需要的记录，在这里生成</h3>
              <p>创建后可查看实际进度，完成后下载并核对凭据。</p>
            </div>
          </c:otherwise>
        </c:choose>
      </section>
    </div>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
