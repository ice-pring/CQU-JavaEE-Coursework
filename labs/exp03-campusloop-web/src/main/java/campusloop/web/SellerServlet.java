package campusloop.web;

import campusloop.persistence.Sql;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

// 卖家主页只装载公开的在售商品与已完成交易数量。
public final class SellerServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var app = Requests.app(request);
    long seller = Requests.number(request, "id");
    campusloop.domain.UserAccount account;
    try {
      account = app.catalog().user(seller);
    } catch (campusloop.application.BusinessException error) {
      throw new campusloop.application.BusinessException(404, "这位卖家的主页暂时找不到了。");
    }
    long actor =
        request.getAttribute("actor") instanceof campusloop.domain.UserAccount user ? user.id() : 0;
    var favorites = app.catalog().favoriteIds(actor == 0 ? null : Requests.subject(request));
    request.setAttribute("seller", account);
    request.setAttribute("sellerBio", app.members().profile(seller).get("bio"));
    request.setAttribute(
        "feedbackPage", app.feedback().seller(seller, Requests.pageNumber(request)));
    request.setAttribute(
        "cards",
        app.catalog().publicBySeller(seller, actor).stream()
            .map(item -> new ListingCard(item, favorites.contains(item.id()), null))
            .toList());
    request.setAttribute(
        "completedSales",
        app.database()
            .read(
                connection -> {
                  try (var statement =
                          Sql.prepare(
                              connection,
                              "SELECT COUNT(*) FROM trade_order WHERE seller_id=? AND"
                                  + " status='COMPLETED'",
                              seller);
                      var rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getLong(1);
                  }
                }));
    Requests.page(request, response, "seller", "market");
  }
}
