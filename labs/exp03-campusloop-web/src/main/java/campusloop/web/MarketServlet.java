package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.application.CatalogQuery;
import campusloop.domain.Listing;
import campusloop.matching.MatchCriteria;
import campusloop.matching.MatchScorer;
import campusloop.matching.RankingPolicyFactory;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class MarketServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    String path = request.getServletPath();
    // 兼容已有书签；偏好排序统一使用集市页面，筛选条件随跳转保留。
    if ("/match".equals(path) || "random".equals(Requests.text(request, "sort"))) {
      StringBuilder target =
          new StringBuilder("/market?sort=" + ("/match".equals(path) ? "preferred" : "latest"));
      for (String name :
          List.of(
              "q",
              "category",
              "campus",
              "budget",
              "condition",
              "delivery",
              "pickup",
              "strategy",
              "page")) {
        String value = Requests.text(request, name);
        if (!value.isEmpty())
          target
              .append('&')
              .append(name)
              .append('=')
              .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
      }
      Requests.redirect(request, response, target.toString());
      return;
    }
    boolean favorites = "/favorites".equals(path), mine = "/mine".equals(path);
    var subject = Requests.subject(request);
    String keyword = Requests.text(request, "q");
    String sort = Requests.text(request, "sort");
    int page;
    BigDecimal budget;
    try {
      page =
          Requests.text(request, "page").isEmpty()
              ? 1
              : Integer.parseInt(Requests.text(request, "page"));
      budget =
          Requests.text(request, "budget").isEmpty()
              ? null
              : new BigDecimal(Requests.text(request, "budget"));
    } catch (NumberFormatException error) {
      throw new BusinessException(400, "预算或页码的格式有误，请检查后重试。");
    }
    CatalogQuery query =
        new CatalogQuery(
            keyword,
            Requests.text(request, "category"),
            Requests.text(request, "campus"),
            budget,
            Requests.text(request, "condition"),
            sort.isBlank() ? (keyword.isBlank() ? "latest" : "relevance") : sort,
            page,
            favorites,
            mine,
            Requests.text(request, "delivery"));
    var app = Requests.app(request);
    List<ListingCard> cards;
    long total;
    String pickup = Requests.text(request, "pickup");
    boolean matching = "preferred".equals(query.sort());
    var policy = RankingPolicyFactory.create("CONDITION_FIRST");
    if (!favorites && !mine) {
      String strategy = Requests.text(request, "strategy");
      try {
        policy = RankingPolicyFactory.create(strategy.isEmpty() ? "CONDITION_FIRST" : strategy);
      } catch (IllegalArgumentException error) {
        throw new BusinessException(400, "请选择有效的偏好排序方式。");
      }
      request.setAttribute("strategy", policy.id());
      request.setAttribute("strategyLabel", policy.label());
    }
    var catalogPage = app.catalog().page(query, subject, matching);
    MatchCriteria criteria =
        MatchCriteria.of(budget, query.category(), query.keyword(), null, false, pickup);
    List<ListingCard> results = new ArrayList<>();
    for (Listing listing : catalogPage.items()) {
      results.add(
          new ListingCard(
              listing,
              catalogPage.favorites().contains(listing.id()),
              matching ? MatchScorer.score(listing, criteria, policy) : null));
    }
    if (matching) {
      results.sort(
          Comparator.<ListingCard, BigDecimal>comparing(
                  card -> card.score().total(), Comparator.reverseOrder())
              .thenComparingLong(card -> card.listing().id()));
    }
    total = catalogPage.total();
    int start = matching ? Math.min((page - 1) * 12, results.size()) : 0;
    cards = List.copyOf(results.subList(start, Math.min(start + 12, results.size())));
    request.setAttribute("cards", cards);
    request.setAttribute("total", total);
    request.setAttribute("query", query);
    request.setAttribute("keyword", query.keyword());
    request.setAttribute("category", query.category());
    request.setAttribute("campus", query.campus());
    request.setAttribute(
        "budget", budget == null ? "" : budget.stripTrailingZeros().toPlainString());
    request.setAttribute("condition", query.condition());
    request.setAttribute("delivery", query.deliveryMethod());
    request.setAttribute("sort", query.sort());
    request.setAttribute("pageNumber", page);
    request.setAttribute("pageCount", Math.max(1, (total + 11) / 12));
    request.setAttribute("matching", matching);
    request.setAttribute("favorites", favorites);
    request.setAttribute("mine", mine);
    request.setAttribute("pickup", pickup);
    Requests.page(request, response, "market", favorites ? "favorites" : mine ? "mine" : "market");
  }
}
