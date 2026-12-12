package campusloop.web;

import campusloop.domain.UserAccount;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

// 组装商品详情与当前操作能力，并消费本人提交成功的草稿回执。
public final class ListingServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var app = Requests.app(request);
    UserAccount actor = request.getAttribute("actor") instanceof UserAccount user ? user : null;
    var subject = actor == null ? null : Requests.subject(request);
    var detail = app.catalog().detail(Requests.number(request, "id"), subject);
    var listing = detail.listing();
    request.setAttribute("galleryImages", detail.images());
    request.setAttribute("listing", listing);
    request.setAttribute(
        "favorite", actor != null && app.catalog().favoriteIds(subject).contains(listing.id()));
    request.setAttribute("owner", actor != null && actor.id() == listing.sellerId());
    request.setAttribute(
        "canCreateHere",
        actor != null
            && actor.id() != listing.sellerId()
            && app.access()
                .capabilities(
                    subject, campusloop.authorization.AccessTarget.orderDraft(actor.id(), listing))
                .get("order:create"));
    if (Boolean.TRUE.equals(request.getAttribute("canCreateHere")))
      request.setAttribute("addresses", app.addressBook().forTrade(subject, false));
    // 成功回执同时匹配本人和目标商品，只消费一次，供浏览器清理这次提交的草稿。
    var session = request.getSession(false);
    if (actor != null
        && session != null
        && session.getAttribute("listingDraftReceipt") instanceof java.util.Map<?, ?> receipt
        && Long.valueOf(actor.id()).equals(receipt.get("owner"))
        && Long.valueOf(listing.id()).equals(receipt.get("listing"))) {
      request.setAttribute("listingDraftReceipt", receipt);
      session.removeAttribute("listingDraftReceipt");
    }
    Requests.page(request, response, "listing", "market");
  }
}
