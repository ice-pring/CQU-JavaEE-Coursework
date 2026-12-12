<%@ page pageEncoding="UTF-8" %><%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="权限治理"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / GOVERNANCE</p>
        <h1>把授权，管理得清楚。</h1>
        <p>从角色、继承和数据范围出发，预演每一次治理变更。</p>
      </div><a class="button text compact" href="${base}/access"><u:icon name="visibility"/>授权诊断</a><span class="tag neutral">当前策略 v${governance.revision}</span>
    </div>
    <c:if test="${not empty formError}">
      <div class="notice error form-error" role="alert"><u:icon name="info"/><span><c:out value="${formError}"/></span>
      </div>
    </c:if>
    <div class="governance-overview">
      <div><u:icon name="person"/><strong>${governance.userCount}</strong><span>账号</span>
      </div>
      <div><u:icon name="shield"/><strong>${governance.roleCount}</strong><span>角色</span>
      </div>
      <div><u:icon name="verified"/><strong>${governance.grantCount}</strong><span>直接授权</span>
      </div><a href="#members">管理账号分配<u:icon name="arrow_forward"/></a>
    </div>
    <div class="governance-layout">
      <aside class="panel role-picker">
        <div class="panel-heading">
          <h2>三类身份</h2>
        </div>
        <nav aria-label="选择管理角色">
          <c:forEach items="${governance.roles}" var="role"><a class="role-link ${role.code eq governance.selectedRole.code ? 'selected' : ''}" href="${base}/governance?role=${role.code}"><span class="role-status ${role.enabled ? 'enabled' : ''}"></span><span><strong><c:out value="${role.label}"/></strong><small class="mono">${role.code}</small></span><u:icon name="chevron_right"/></a>
          </c:forEach>
        </nav>
        <p class="muted">子角色沿启用的父角色继承权限。停用角色会停止提供对应继承路径。</p>
      </aside>
      <div class="role-editor">
        <form class="panel policy-form" action="${base}/governance" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="role"><input type="hidden" name="revision" value="${governance.revision}">
          <div class="panel-heading">
            <h2>${governance.creating ? '创建一个清楚的角色' : '角色与授权配置'}</h2><span class="tag ${roleForm.enabled ? 'success' : 'neutral'}">${roleForm.enabled ? '启用' : '停用'}</span>
          </div>
          <div class="field-row">
            <label class="field"><span>角色编码</span><input name="role" class="mono" value="<c:out value='${roleForm.code}'/>" maxlength="32" pattern="[A-Z][A-Z0-9_]{1,31}" required ${not governance.creating ? 'readonly' : ''} placeholder="例如：TIGER_REVIEWER">
            </label>
            <label class="field"><span>角色名称</span><input name="label" value="<c:out value='${roleForm.label}'/>" maxlength="48" required placeholder="例如：虎溪商品审核">
            </label>
          </div>
          <label class="inline-check role-enable"><input type="checkbox" name="enabled" value="true" ${roleForm.enabled ? 'checked' : ''}>启用此角色及其继承路径</label>
          <div class="role-relations"><fieldset class="policy-choices"><legend>继承哪些父角色</legend>
            <c:forEach items="${governance.roles}" var="role">
              <c:if test="${role.code ne governance.selectedRole.code}">
                <label><input type="checkbox" name="parent" value="${role.code}" ${roleForm.parents.contains(role.code) ? 'checked' : ''}><span><c:out value="${role.label}"/><small class="mono">${role.code}</small></span>
                </label>
              </c:if>
            </c:forEach></fieldset><fieldset class="policy-choices"><legend>与哪些角色互斥</legend>
            <c:forEach items="${governance.roles}" var="role">
              <c:if test="${role.code ne governance.selectedRole.code}">
                <label><input type="checkbox" name="mutex" value="${role.code}" ${roleForm.mutexes.contains(role.code) ? 'checked' : ''}><span><c:out value="${role.label}"/><small class="mono">${role.code}</small></span>
                </label>
              </c:if>
            </c:forEach></fieldset>
          </div>
          <div class="section-heading grant-heading">
            <div>
              <h3>此角色直接提供的授权</h3>
              <p class="muted">父角色的授权自动继承。同一权限可以配置多条范围。</p>
            </div><button type="button" class="button tonal compact" data-add-grant><u:icon name="add"/>添加授权</button>
          </div>
          <div class="grant-rows" data-grant-rows>
            <c:forEach items="${roleForm.grants}" var="grant">
              <div class="grant-row" data-grant-row>
                <label class="field"><span>权限</span>
                  <select name="grantPermission" aria-label="授权权限">
                    <option value="">选择权限</option>
                    <c:forEach items="${permissionOptions}" var="permission">
                      <option value="${permission.code}" data-target-kind="${permission.kind}" ${grant.permissionCode eq permission.code ? 'selected' : ''}>${permission.label}</option>
                    </c:forEach>
                  </select>
                </label>
                <label class="field"><span>数据范围</span>
                  <select name="grantScope" aria-label="授权数据范围">
                    <option value="OWN" ${grant.scope eq 'OWN' ? 'selected' : ''}>本人相关</option>
                    <option value="CAMPUS" ${grant.scope eq 'CAMPUS' ? 'selected' : ''}>被管理校区</option>
                    <option value="ITEM" ${grant.scope eq 'ITEM' ? 'selected' : ''}>指定商品</option>
                    <option value="ALL" ${grant.scope eq 'ALL' ? 'selected' : ''}>全部目标</option>
                  </select>
                </label>
                <label class="field grant-reference"><span>商品编号</span><input name="grantReference" aria-label="指定商品编号" value="<c:out value='${grant.reference}'/>" maxlength="18" inputmode="numeric" placeholder="仅指定商品时填写">
                </label><button type="button" class="icon-button" data-remove-grant aria-label="移除此授权"><u:icon name="close"/></button>
              </div>
            </c:forEach>
          </div>
          <div class="scope-guide"><span><strong>本人相关</strong>自己的商品或参与的订单</span><span><strong>被管理校区</strong>按账号的管理校区分配</span><span><strong>指定商品</strong>商品及关联订单</span><span><strong>全部目标</strong>当前这项权限的全部目标</span>
          </div>
          <div class="form-bottom"><span class="muted">下一步查看完整影响预演</span><button class="button filled">预演角色变更<u:icon name="arrow_forward"/></button>
          </div>
        </form>
        <c:if test="${not governance.creating}">
          <section class="panel snapshot-panel">
            <div class="panel-heading">
              <h2>给当前策略留一份快照</h2><u:icon name="history"/>
            </div>
            <form action="${base}/governance" method="post" class="snapshot-form"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="snapshot"><input type="hidden" name="role" value="${governance.selectedRole.code}">
              <label class="field"><span>快照名称</span><input name="label" maxlength="80" required placeholder="例如：审核范围调整前">
              </label><button class="button tonal">保存快照</button>
            </form>
            <c:if test="${not empty governance.snapshots}">
              <div class="snapshot-list">
                <c:forEach items="${governance.snapshots}" var="snapshot">
                  <div><span><strong><c:out value="${snapshot.label}"/></strong><small>${snapshot.time} · v${snapshot.revision} · <c:out value="${snapshot.actor}"/></small></span>
                    <form action="${base}/governance" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="restore"><input type="hidden" name="snapshot" value="${snapshot.id}"><input type="hidden" name="revision" value="${governance.revision}"><button class="button text compact">预演恢复<u:icon name="refresh"/></button>
                    </form>
                  </div>
                </c:forEach>
              </div>
            </c:if>
          </section>
        </c:if>
      </div>
    </div>
    <section class="panel members-panel" id="members">
      <div class="panel-heading">
        <div>
          <p class="eyebrow">PEOPLE & SCOPE</p>
          <h2>把角色分配给合适的人</h2>
        </div><span class="tag neutral">个人校区与管理校区分别保存</span>
      </div>
      <div class="table-scroll"><table class="data-table"><thead><tr><th>账号</th><th>个人校区</th><th>直接分配角色</th><th>被管理校区</th><th>当前状态</th><th>管理</th></tr></thead><tbody>
        <c:forEach items="${governance.users}" var="entry"><tr><td><strong><c:out value="${entry.account.name}"/></strong><small class="mono"><c:out value="${entry.account.username}"/> · #${entry.account.id}</small></td><td>${entry.account.campus}</td><td>
          <div class="table-badges">
            <c:forEach items="${entry.roles}" var="code"><span class="tag neutral mono">${code}</span>
            </c:forEach>
          </div></td><td>
          <c:forEach items="${entry.campuses}" var="campus" varStatus="loop">${loop.first ? '' : '、'}${campus}</c:forEach>
          <c:if test="${empty entry.campuses}"><span class="muted">待分配</span>
          </c:if></td><td><span class="tag ${entry.account.enabled() ? 'success' : 'neutral'}">${entry.account.enabled() ? '登录启用' : '登录停用'}</span>
          <c:if test="${entry.account.frozen}"><span class="tag pending">交易冻结</span>
          </c:if></td><td><a class="button text compact" href="${base}/governance?user=${entry.account.id}#member-editor">调整<u:icon name="chevron_right"/></a></td></tr>
        </c:forEach></tbody></table>
      </div>
      <c:if test="${governance.pages gt 1}">
        <nav class="pagination" aria-label="账号分页">
          <c:if test="${governance.page gt 1}"><a class="button outlined compact" href="${base}/governance?page=${governance.page - 1}#members">上一页</a>
          </c:if><span>第${governance.page} / ${governance.pages}页</span>
          <c:if test="${governance.page lt governance.pages}"><a class="button outlined compact" href="${base}/governance?page=${governance.page + 1}#members">下一页</a>
          </c:if>
        </nav>
      </c:if>
    </section>
    <c:if test="${not empty governance.selectedUser}">
      <div class="member-editor" id="member-editor">
        <form class="panel" action="${base}/governance" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="membership"><input type="hidden" name="user" value="${governance.selectedUser.id}"><input type="hidden" name="revision" value="${governance.revision}">
          <div class="panel-heading">
            <h2>调整<c:out value="${governance.selectedUser.name}"/>的授权</h2><u:icon name="person"/>
          </div><fieldset class="policy-choices member-role-choices"><legend>直接分配角色</legend>
          <c:forEach items="${governance.roles}" var="role">
            <label><input type="checkbox" name="roleCode" value="${role.code}" ${governance.userRoles.contains(role.code) ? 'checked' : ''}><span><c:out value="${role.label}"/><small class="mono">${role.code}${role.enabled ? '' : '（已停用）'}</small></span>
            </label>
          </c:forEach></fieldset><fieldset class="policy-choices campus-choices"><legend>被管理校区</legend>
          <label><input type="checkbox" name="managedCampus" value="虎溪校区" ${governance.userCampuses.contains('虎溪校区') ? 'checked' : ''}>虎溪校区</label>
          <label><input type="checkbox" name="managedCampus" value="沙坪坝校区" ${governance.userCampuses.contains('沙坪坝校区') ? 'checked' : ''}>沙坪坝校区</label></fieldset><button class="button filled">预演分配变更<u:icon name="arrow_forward"/></button>
        </form>
        <c:if test="${governance.canManageSelected}">
          <form class="panel account-state-form" action="${base}/governance" method="post"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="action" value="account"><input type="hidden" name="user" value="${governance.selectedUser.id}"><input type="hidden" name="revision" value="${governance.revision}">
            <div class="panel-heading">
              <h2>账户与交易资格</h2><u:icon name="shield"/>
            </div>
            <label class="field"><span>处理方式</span>
              <select name="operation" aria-label="账户处理方式">
                <option value="${governance.selectedUser.frozen ? 'unfreeze' : 'freeze'}">${governance.selectedUser.frozen ? '恢复新增交易资格' : '冻结新增交易，保留已有履约'}</option>
                <option value="${governance.selectedUser.enabled() ? 'disable' : 'enable'}">${governance.selectedUser.enabled() ? '停用登录账户' : '启用登录账户'}</option>
              </select>
            </label>
            <label class="field"><span>处理原因</span><textarea name="reason" maxlength="300" required rows="3" placeholder="说明本次处理的具体原因。"><c:out value="${param.reason}"/></textarea>
            </label>
            <p class="muted account-state-help">冻结会联动下架在售和待审商品，已预订订单继续履约。解冻后由卖家重新提交商品审核。</p><button class="button outlined">预演资格调整<u:icon name="arrow_forward"/></button>
          </form>
        </c:if>
      </div>
    </c:if>
    <template id="grant-row-template">
    <div class="grant-row" data-grant-row>
      <label class="field"><span>权限</span>
        <select name="grantPermission" aria-label="授权权限">
          <option value="">选择权限</option>
          <c:forEach items="${permissionOptions}" var="permission">
            <option value="${permission.code}" data-target-kind="${permission.kind}">${permission.label}</option>
          </c:forEach>
        </select>
      </label>
      <label class="field"><span>数据范围</span>
        <select name="grantScope" aria-label="授权数据范围">
          <option value="OWN">本人相关</option>
          <option value="CAMPUS">被管理校区</option>
          <option value="ITEM">指定商品</option>
          <option value="ALL">全部目标</option>
        </select>
      </label>
      <label class="field grant-reference"><span>商品编号</span><input name="grantReference" aria-label="指定商品编号" maxlength="18" inputmode="numeric" placeholder="仅指定商品时填写">
      </label><button type="button" class="icon-button" data-remove-grant aria-label="移除此授权"><u:icon name="close"/></button>
    </div></template>
    <%@ include file="partials/footer.jspf" %>
  </body>
</html>
