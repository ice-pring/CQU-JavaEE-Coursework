<%@ page pageEncoding="UTF-8" %>
<%@ include file="partials/init.jspf" %><c:set var="pageTitle" value="${editing ? '修改商品' : '发布闲置'}"/>
<!DOCTYPE html>
<html lang="zh-CN">
  <head><%@ include file="partials/head.jspf" %>
  </head>
  <body><%@ include file="partials/header.jspf" %>
    <div class="page-heading">
      <div>
        <p class="eyebrow">CAMPUSLOOP / SHARE</p>
        <h1>${editing ? '把好物的信息，再完善一些。' : '为好物，找到下一位主人。'}</h1>
        <p>清晰的照片、真实的成色说明，会让交接更顺利。</p>
      </div><a class="button text" href="${base}/mine">返回我的发布<u:icon name="arrow_forward"/></a>
    </div>
    <form class="panel form-panel" action="${base}/${editing ? 'edit' : 'publish'}" method="post" enctype="multipart/form-data" data-listing-form data-draft-item="${editing ? listing.id : 0}" data-draft-version="${editing ? editVersion : 0}" data-draft-error="${not empty formError}"><input type="hidden" name="csrf" value="${csrf}"><input type="hidden" name="draftToken" value="">
      <c:if test="${editing}"><input type="hidden" name="id" value="${listing.id}"><input type="hidden" name="version" value="${editVersion}">
      </c:if>
      <c:if test="${not empty editSuggestion}">
        <div class="notice warning form-error"><u:icon name="info"/><span>上次修改建议：<c:out value="${editSuggestion}"/></span>
        </div>
      </c:if>
      <c:if test="${not empty formError}">
        <div class="notice error form-error"><u:icon name="info"/><span><c:out value="${formError}"/></span>
        </div>
      </c:if>
      <div class="listing-draft-bar" data-listing-draft hidden>
        <div><strong data-draft-status role="status">填写的文字会自动保存</strong><small>草稿保存在当前浏览器；恢复后请重新选择本地照片。</small></div>
        <div class="listing-draft-actions"><button class="button text compact" type="button" data-draft-restore hidden>恢复草稿</button><button class="button text compact" type="button" data-draft-discard hidden>舍弃草稿</button></div>
      </div>
      <h2 class="form-section-title"><span>1</span>让大家看看它</h2>
      <p class="form-top-note">用不同角度呈现商品、配件与使用痕迹，第一张作为封面。</p>
      <div class="gallery-editor" data-gallery-editor data-base="${base}">
        <input type="hidden" name="galleryEditor" value="1"><input type="hidden" name="photoOrder" value="" data-photo-order>
        <div class="editor-photo-list" data-editor-photo-list>
          <c:forEach items="${galleryImages}" var="photo" varStatus="photoIndex">
            <article class="editor-photo" data-existing-photo="<c:out value='${photo}'/>"><img src="${base}/<c:out value='${photo}'/>" alt="已上传的第${photoIndex.count}张照片">
            <label><input type="checkbox" name="keepPhoto" value="<c:out value='${photo}'/>" checked>保留此照片</label>
          </article>
        </c:forEach>
      </div>
      <div data-photo-selection>
      </div>
      <label class="upload-zone gallery-upload-zone"><u:icon name="photo_camera"/><strong data-upload-label>添加商品照片</strong><small>1—6张 · 单张5MiB以内 · JPEG或PNG · 最多1600万像素</small><input type="file" name="photo" accept="image/jpeg,image/png" multiple ${editing ? '' : 'required'} data-gallery-input aria-label="选择商品照片">
      </label>
      <div class="gallery-editor-footer"><span data-gallery-count aria-live="polite">${fn:length(galleryImages)} / 6张</span><span>可调整顺序，或将任意一张设为封面</span>
      </div>
      <p class="field-error gallery-editor-error" role="alert" data-gallery-error hidden>
      </p>
    </div>
    <label class="field"><span>商品名称</span><input name="title" maxlength="80" required placeholder="例如：陪我上课的轻便双肩包" value="<c:out value='${form.title}'/>">
    </label>
    <label class="field"><span>品牌与型号 <small>选填</small></span><input name="model" maxlength="60" placeholder="例如：Sony α7、Apple Wireless Keyboard" value="<c:out value='${form.model}'/>"><small>填写适用的系列或型号，方便同学搜索和确认规格。</small>
    </label>
    <div class="field-row">
      <label class="field"><span>商品分类</span>
        <select aria-label="商品分类" name="category" required>
          <option value="">选择分类</option>
          <option value="digital" ${form.category eq 'digital' ? 'selected' : ''}>数码设备</option>
          <option value="books" ${form.category eq 'books' ? 'selected' : ''}>书籍文具</option>
          <option value="life" ${form.category eq 'life' ? 'selected' : ''}>生活用品</option>
          <option value="sports" ${form.category eq 'sports' ? 'selected' : ''}>运动户外</option>
          <option value="other" ${form.category eq 'other' ? 'selected' : ''}>其他好物</option>
        </select>
      </label>
      <label class="field"><span>转让价格 / 元</span><input type="number" name="price" min="0.01" max="99999999.99" step="0.01" required placeholder="给它一个合适的价格" value="<c:out value='${form.price}'/>">
      </label>
    </div>
    <h2 class="form-section-title"><span>2</span>认真说明它的状态</h2>
    <label class="field"><span>成色</span>
      <select aria-label="成色" name="condition">
        <option ${form.condition eq '近新' ? 'selected' : ''}>近新</option>
        <option ${form.condition eq '良好' ? 'selected' : ''}>良好</option>
        <option ${form.condition eq '可用' ? 'selected' : ''}>可用</option>
      </select>
    </label>
    <label class="field"><span>商品描述</span><textarea name="description" maxlength="3000" required placeholder="使用多久了？包含哪些配件？交接时可以怎样检查？"><c:out value="${form.description}"/></textarea>
    </label>
    <label class="field"><span>已知瑕疵与使用痕迹</span><textarea name="defects" maxlength="500" rows="3" placeholder="如有划痕、缺件或功能问题，请具体说明。"><c:out value="${form.defects}"/></textarea><small>如未发现已知瑕疵，可留空。描述和实物应保持一致。</small>
    </label>
    <h2 class="form-section-title"><span>3</span>选择合适的交易方式</h2>
    <label class="field"><span>支持的交易方式</span>
      <select name="deliveryModes" data-delivery-modes aria-label="支持的交易方式">
        <option value="BOTH" ${form.deliveryModes eq 'BOTH' ? 'selected' : ''}>校内自提与快递均可</option>
        <option value="PICKUP" ${form.deliveryModes eq 'PICKUP' ? 'selected' : ''}>仅校内自提</option>
        <option value="COURIER" ${form.deliveryModes eq 'COURIER' ? 'selected' : ''}>仅快递配送</option>
      </select><small>买家下单时选择其中一种。快递运费由卖家承担，按商品标价成交。</small>
    </label>
    <div class="field-row">
      <label class="field"><span>商品所在校区</span>
        <select aria-label="商品所在校区" name="campus">
          <c:forEach items="${campusOptions}" var="campus">
            <option ${form.campus eq campus ? 'selected' : ''}><c:out value="${campus}"/>
            </option>
          </c:forEach>
        </select>
      </label>
      <label class="field" data-pickup-field><span>建议自提地点</span><input name="pickup" maxlength="80" ${form.deliveryModes eq 'COURIER' ? '' : 'required'} placeholder="例如：图书馆南门" value="<c:out value='${form.pickup}'/>">
      </label>
    </div>
    <div class="form-bottom"><small>提交后进入审核，通过后会出现在闲置集市。</small><button class="button filled" type="submit">${editing ? '保存并重新审核' : '提交审核'}<u:icon name="arrow_forward"/></button>
    </div>
  </form>
  <%@ include file="partials/footer.jspf" %>
</body>
</html>
