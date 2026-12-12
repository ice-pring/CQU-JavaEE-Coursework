package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.application.GalleryUpdate;
import campusloop.application.ListingDraft;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 发布与编辑复用表单；失败时保留文本输入，图片以浏览器重新选择为准。
public final class PublishServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var subject = Requests.subject(request);
    boolean editing = "/edit".equals(request.getServletPath());
    request.setAttribute("editing", editing);
    if (editing) {
      var detail = Requests.app(request).catalog().detail(Requests.number(request, "id"), subject);
      var listing = detail.listing();
      request.setAttribute("galleryImages", detail.images());
      if (listing.sellerId() != actor.id()) throw new BusinessException(404, "这件商品暂时找不到了。");
      Requests.app(request)
          .access()
          .require(
              subject,
              campusloop.authorization.Permission.LISTING_EDIT,
              campusloop.authorization.AccessTarget.listing(listing));
      if (!"WITHDRAWN".equals(listing.status()))
        throw new BusinessException(409, "请先在我的发布中撤回商品，再修改内容。");
      request.setAttribute("listing", listing);
      request.setAttribute(
          "form",
          Map.of(
              "title",
              listing.title(),
              "category",
              listing.category(),
              "campus",
              listing.campus(),
              "pickup",
              listing.pickupPoint(),
              "price",
              listing.getPrice(),
              "condition",
              listing.condition(),
              "description",
              listing.description(),
              "defects",
              listing.defects(),
              "deliveryModes",
              listing.deliveryModes(),
              "model",
              listing.model()));
      request.setAttribute("editVersion", listing.rowVersion());
      var history =
          Requests.app(request).members().history(listing.id(), Requests.subject(request));
      if (!history.isEmpty() && "退回修改".equals(history.get(0).get("label")))
        request.setAttribute("editSuggestion", history.get(0).get("reason"));
    } else {
      Requests.app(request)
          .access()
          .require(
              subject,
              campusloop.authorization.Permission.LISTING_PUBLISH,
              campusloop.authorization.AccessTarget.draft(actor.id(), actor.campus()));
      request.setAttribute(
          "form", Map.of("campus", actor.campus(), "condition", "良好", "deliveryModes", "BOTH"));
    }
    Requests.page(request, response, "publish", "mine");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var app = Requests.app(request);
    boolean editing = "/edit".equals(request.getServletPath());
    request.setAttribute("editing", editing);
    long id = editing ? Requests.number(request, "id") : 0;
    int version = editing ? Requests.version(request, "version") : 0;
    if (editing) {
      var detail = app.catalog().detail(id, Requests.subject(request));
      var listing = detail.listing();
      request.setAttribute("galleryImages", detail.images());
      if (listing.sellerId() != actor.id()) throw new BusinessException(404, "这件商品暂时找不到了。");
      request.setAttribute("listing", listing);
      request.setAttribute("editVersion", version);
    }
    Map<String, String> form = new LinkedHashMap<>();
    for (String field :
        new String[] {
          "title",
          "category",
          "campus",
          "pickup",
          "price",
          "condition",
          "description",
          "defects",
          "deliveryModes",
          "model"
        }) form.put(field, Requests.text(request, field));
    request.setAttribute("form", form);
    List<String> uploadedImages = new ArrayList<>();
    try {
      BigDecimal price;
      try {
        price = new BigDecimal(form.get("price"));
      } catch (NumberFormatException error) {
        throw new BusinessException(422, "请填写有效的商品价格。");
      }
      ListingDraft draft =
          new ListingDraft(
              form.get("title"),
              form.get("category"),
              form.get("campus"),
              form.get("pickup"),
              price,
              form.get("condition"),
              form.get("description"),
              form.get("defects"),
              form.get("deliveryModes"),
              form.get("model"));
      boolean multipart =
          request.getContentType() != null
              && request
                  .getContentType()
                  .toLowerCase(java.util.Locale.ROOT)
                  .startsWith("multipart/form-data");
      app.access()
          .require(
              Requests.subject(request),
              campusloop.authorization.Permission.LISTING_PUBLISH,
              campusloop.authorization.AccessTarget.draft(actor.id(), draft.campus()));
      if (editing)
        app.access()
            .require(
                Requests.subject(request),
                campusloop.authorization.Permission.LISTING_EDIT,
                campusloop.authorization.AccessTarget.listing(
                    (campusloop.domain.Listing) request.getAttribute("listing")));
      // 先完成身份及表单校验，再处理照片；后续失败按数据库引用事实补偿新上传的文件。
      var parts =
          multipart
              ? request.getParts().stream()
                  .filter(part -> "photo".equals(part.getName()) && part.getSize() > 0)
                  .toList()
              : List.<jakarta.servlet.http.Part>of();
      if (parts.size() > GalleryUpdate.MAX_PHOTOS) throw new BusinessException(422, "商品照片最多上传6张。");
      for (var part : parts) uploadedImages.add(PhotoStorage.save(part, app.uploads(), true));
      String suppliedOrder = Requests.text(request, "photoOrder");
      if (suppliedOrder.length() > 2048) throw new BusinessException(422, "照片排序内容过长，请重新选择。");
      List<String> order =
          suppliedOrder.isEmpty() ? List.of() : Arrays.asList(suppliedOrder.split("\\|", -1));
      if (editing) {
        String[] selected = request.getParameterValues("keepPhoto");
        @SuppressWarnings("unchecked")
        List<String> current = (List<String>) request.getAttribute("galleryImages");
        // 增强表单明确传入保留项，普通表单沿用原图或用新上传的图片替换。
        List<String> retained =
            "1".equals(Requests.text(request, "galleryEditor"))
                ? (selected == null ? List.of() : Arrays.asList(selected))
                : uploadedImages.isEmpty() ? current : List.of();
        app.listingService()
            .resubmitGallery(
                Requests.subject(request),
                id,
                version,
                draft,
                new GalleryUpdate(retained, uploadedImages, order));
      } else {
        var images = new GalleryUpdate(List.of(), uploadedImages, order).resolve(List.of());
        id = app.listingService().publishGallery(Requests.subject(request), draft, images);
      }
      Requests.flash(request, editing ? "修改已提交审核，通过后重新展示" : "商品已提交审核，通过后会出现在集市中");
      String draftToken = Requests.text(request, "draftToken");
      // 只在业务提交成功后回传草稿回执；浏览器据此清理本次提交对应的文字版本。
      if (!draftToken.isEmpty() && draftToken.length() <= 80)
        request
            .getSession()
            .setAttribute(
                "listingDraftReceipt",
                Map.of(
                    "owner",
                    actor.id(),
                    "listing",
                    id,
                    "item",
                    editing ? id : 0L,
                    "version",
                    version,
                    "token",
                    draftToken));
      Requests.redirect(request, response, "/listing?id=" + id);
    } catch (javax.imageio.IIOException error) {
      uploadedImages.forEach(
          image -> PhotoStorage.discardUnreferenced(app, image, request.getServletContext()));
      response.setStatus(422);
      request.setAttribute("formError", "图片文件无法读取，请重新选择JPEG或PNG照片。");
      Requests.page(request, response, "publish", "mine");
    } catch (BusinessException error) {
      uploadedImages.forEach(
          image -> PhotoStorage.discardUnreferenced(app, image, request.getServletContext()));
      if (error instanceof campusloop.authorization.AccessDenied) throw error;
      response.setStatus(error.getStatus());
      request.setAttribute("formError", error.getMessage());
      Requests.page(request, response, "publish", "mine");
    } catch (IOException | RuntimeException error) {
      uploadedImages.forEach(
          image -> PhotoStorage.discardUnreferenced(app, image, request.getServletContext()));
      throw error;
    }
  }
}
