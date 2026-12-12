package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.persistence.Sql;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;

// 提交明确的收藏目标状态；在事务内复核资格与可见性，使重试保持相同结果。
public final class FavoriteServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    long actor = Requests.actor(request).id(), listing = Requests.number(request, "id");
    String savedText = Requests.text(request, "saved");
    if (!java.util.Set.of("true", "false").contains(savedText))
      throw new BusinessException(400, "收藏状态无效。");
    boolean saved = Boolean.parseBoolean(savedText);
    var app = Requests.app(request);
    app.database()
        .transaction(
            connection -> {
              campusloop.authorization.AccessControl.personal(
                  connection, Requests.subject(request));
              var current =
                  campusloop.persistence.CatalogRepository.get(connection, listing, false);
              if (!campusloop.authorization.AccessControl.listingVisible(
                  connection, Requests.subject(request), current))
                throw new BusinessException(404, "这件商品暂时找不到了。");
              if (saved)
                Sql.update(
                    connection,
                    "MERGE INTO favorite(user_id,listing_id,created_at) KEY(user_id,listing_id)"
                        + " VALUES(?,?,?)",
                    actor,
                    listing,
                    LocalDateTime.now(app.clock()));
              else
                Sql.update(
                    connection,
                    "DELETE FROM favorite WHERE user_id=? AND listing_id=?",
                    actor,
                    listing);
              return null;
            });
    if ("application/json".equals(request.getHeader("Accept"))) {
      response.setContentType("application/json;charset=UTF-8");
      response.getWriter().write("{\"saved\":" + saved + "}");
    } else {
      Requests.flash(request, saved ? "已加入收藏" : "已移出收藏");
      Requests.redirect(request, response, Requests.returnPath(request));
    }
  }
}
