package campusloop.web;

import campusloop.domain.Listing;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;

// 随机发现独立于列表筛选；每次只返回一件当前可浏览的他人商品。
public final class RandomListingServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    long previous =
        Requests.text(request, "previous").isEmpty() ? 0 : Requests.number(request, "previous");
    String base = request.getContextPath();
    var item = Requests.app(request).catalog().randomAvailable(Requests.subject(request), previous);
    response.setContentType("application/json;charset=UTF-8");
    response
        .getWriter()
        .write(
            "{\"item\":"
                + Json.encode(item.map(listing -> data(listing, base)).orElse(null))
                + "}");
  }

  private static Map<String, Object> data(Listing item, String base) {
    return Map.ofEntries(
        Map.entry("id", item.id()), Map.entry("title", item.title()),
        Map.entry("price", item.getPrice()), Map.entry("originalPrice", item.getOriginalPrice()),
        Map.entry("condition", item.condition()), Map.entry("category", item.getCategoryLabel()),
        Map.entry("campus", item.campus()), Map.entry("delivery", item.getDeliveryLabel()),
        Map.entry("sellerName", item.sellerName()), Map.entry("sellerId", item.sellerId()),
        Map.entry("image", base + "/" + item.image()),
            Map.entry("href", base + "/listing?id=" + item.id()));
  }
}
