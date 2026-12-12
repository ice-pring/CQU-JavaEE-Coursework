package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.authorization.AccessControl;
import campusloop.domain.OrderStatus;
import campusloop.persistence.CatalogRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;

// 解析订单页面参数和动作请求，实际迁移、参与身份及并发检查统一交给订单服务。
public final class OrderServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var app = Requests.app(request);
    if ("/transactions".equals(request.getServletPath()))
      app.access()
          .require(
              Requests.subject(request),
              campusloop.authorization.Permission.AUDIT,
              campusloop.authorization.AccessTarget.entryPoint());
    if (!Requests.text(request, "id").isBlank()) {
      detail(request, response, Requests.number(request, "id"));
    } else {
      String side = Requests.text(request, "side");
      if (side.isBlank()) side = "all";
      if (!Set.of("all", "buying", "selling").contains(side))
        throw new BusinessException(400, "订单筛选条件无效。");
      String state = Requests.text(request, "status");
      if (state.isEmpty()) state = "all";
      String keyword = Requests.text(request, "q");
      boolean oversight = "/transactions".equals(request.getServletPath());
      var result =
          app.orders()
              .page(
                  Requests.subject(request),
                  side,
                  state,
                  keyword,
                  Requests.pageNumber(request),
                  oversight);
      request.setAttribute("oversight", oversight);
      request.setAttribute("orderPath", oversight ? "/transactions" : "/orders");
      request.setAttribute("orders", result.get("items"));
      request.setAttribute("side", side);
      request.setAttribute("status", state);
      request.setAttribute("orderKeyword", keyword);
      request.setAttribute("orderPage", result);
      Requests.page(request, response, "orders", oversight ? "transactions" : "orders");
    }
  }

  static void detail(HttpServletRequest request, HttpServletResponse response, long id)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var app = Requests.app(request);
    var subject = Requests.subject(request);
    var order = app.orders().get(id, subject);
    request.setAttribute("order", order);
    request.setAttribute(
        "orderListingVisible",
        app.database()
            .snapshot(
                c -> AccessControl.listingVisible(
                    c, subject, CatalogRepository.get(c, order.listingId(), false))));
    request.setAttribute("galleryImages", app.orders().photos(id, subject));
    request.setAttribute("events", app.orders().events(order.id(), subject));
    request.setAttribute("buyer", app.catalog().user(order.buyerId()));
    request.setAttribute("seller", app.catalog().user(order.sellerId()));
    boolean buyer = actor.id() == order.buyerId();
    boolean seller = actor.id() == order.sellerId();
    var allowed =
        app.access().capabilities(subject, campusloop.authorization.AccessTarget.order(order));
    request.setAttribute("isBuyer", buyer);
    request.setAttribute("isSeller", seller);
    request.setAttribute("observer", !buyer && !seller);
    if (buyer || seller)
      request.setAttribute(
          "delivery",
          app.database()
              .snapshot(
                  c -> {
                    campusloop.persistence.OrderRepository.authorized(c, id, subject);
                    return campusloop.persistence.FulfillmentStore.details(c, id);
                  }));
    if (seller && order.isCourier() && order.status() == OrderStatus.WAITING_HANDOVER)
      request.setAttribute("addresses", app.addressBook().forTrade(subject, true));
    boolean overdue = order.overdue(java.time.LocalDateTime.now(app.clock()));
    request.setAttribute("acceptanceExpired", overdue);
    request.setAttribute(
        "canAccept",
        !overdue
            && order.status().next("accept", buyer, seller) != null
            && allowed.get("order:accept"));
    request.setAttribute(
        "canHandover",
        order.status().next("handover", buyer, seller) != null && allowed.get("order:handover"));
    request.setAttribute(
        "canConfirm",
        order.status().next("confirm", buyer, seller) != null && allowed.get("order:confirm"));
    request.setAttribute(
        "canCancel",
        !overdue
            && order.status().next("cancel", buyer, seller) != null
            && allowed.get("order:cancel"));
    var feedback = app.feedback().forOrder(id, subject);
    request.setAttribute("feedback", feedback);
    request.setAttribute(
        "canFeedback",
        buyer
            && order.status() == OrderStatus.COMPLETED
            && feedback.isEmpty()
            && allowed.get("order:feedback"));
    Requests.page(request, response, "order", !buyer && !seller ? "transactions" : "orders");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response) {
    var actor = Requests.actor(request);
    String action = Requests.text(request, "action");
    long id;
    int version;
    try {
      version = Integer.parseInt(Requests.text(request, "version"));
    } catch (NumberFormatException error) {
      throw new BusinessException(400, "页面版本无效，请刷新后再试。");
    }
    if ("create".equals(action)) {
      String method = Requests.text(request, "deliveryMethod");
      if (request.getParameterValues("deliveryMethod") == null
          || request.getParameterValues("deliveryMethod").length != 1)
        throw new BusinessException(422, "请选择一种交易方式。");
      id =
          Requests.app(request)
              .orderService()
              .create(
                  Requests.subject(request),
                  Requests.number(request, "listingId"),
                  version,
                  Requests.text(request, "requestKey"),
                  new campusloop.application.DeliverySelection(
                      method,
                      "COURIER".equals(method) ? Requests.number(request, "addressId") : 0));
    } else {
      campusloop.application.ShippingInput shipping = null;
      if ("handover".equals(action) && !Requests.text(request, "carrier").isEmpty())
        shipping =
            new campusloop.application.ShippingInput(
                Requests.number(request, "senderAddressId"),
                Requests.text(request, "carrier"),
                Requests.text(request, "tracking"));
      id =
          Requests.app(request)
              .orderService()
              .act(
                  Requests.subject(request),
                  Requests.number(request, "id"),
                  action,
                  version,
                  Requests.text(request, "requestKey"),
                  shipping);
    }
    Requests.flash(request, "create".equals(action) ? "交易已发起，商品已为你预订" : "订单进度已更新");
    Requests.redirect(request, response, "/orders?id=" + id);
  }
}
