package campusloop.web;

import campusloop.application.BusinessException;
import campusloop.domain.UserAccount;
import campusloop.persistence.Sql;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;

// 上传内容按关联商品的当前可见性访问，存储目录位于WAR之外。
public final class MediaServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    String name = request.getPathInfo();
    if (name == null || !name.matches("/[a-f0-9-]{36}\\.png"))
      throw new BusinessException(404, "图片暂时找不到了。");
    var app = Requests.app(request);
    var subject =
        request.getAttribute("actor") instanceof UserAccount ? Requests.subject(request) : null;
    boolean visible =
        app.database()
            .snapshot(
                connection -> {
                  // 换封面后，旧图片仍可能是历史订单的快照；订单参与人继续拥有这份证据的读取权。
                  try (var statement =
                          Sql.prepare(
                              connection,
                              "SELECT id FROM listing WHERE image_path=? UNION SELECT listing_id"
                                  + " FROM listing_photo WHERE image_path=?",
                              "media" + name,
                              "media" + name);
                      var rows = statement.executeQuery()) {
                    while (rows.next())
                      if (campusloop.authorization.AccessControl.listingVisible(
                          connection,
                          subject,
                          campusloop.persistence.CatalogRepository.get(
                              connection, rows.getLong(1), false))) return true;
                  }
                  if (subject == null) return false;
                  var policy =
                      campusloop.authorization.PolicyState.actor(connection, subject.userId());
                  try (var statement =
                          Sql.prepare(
                              connection,
                              "SELECT id FROM trade_order WHERE snapshot_image=? UNION SELECT"
                                  + " order_id FROM order_photo WHERE image_path=?",
                              "media" + name,
                              "media" + name);
                      var rows = statement.executeQuery()) {
                    while (rows.next())
                      if (campusloop.authorization.AccessControl.allows(
                          policy,
                          subject,
                          campusloop.authorization.Permission.ORDER_READ,
                          campusloop.authorization.AccessTarget.order(
                              campusloop.persistence.OrderRepository.get(
                                  connection, rows.getLong(1), false)))) return true;
                  }
                  var user = policy.users().get(subject.userId());
                  if (user != null
                      && campusloop.authorization.AccessControl.allows(
                          policy,
                          subject,
                          campusloop.authorization.Permission.CONVERSATION_READ,
                          campusloop.authorization.AccessTarget.user(user)))
                    try (var statement =
                            Sql.prepare(
                                connection,
                                "SELECT id FROM inquiry_thread WHERE context_image=? AND"
                                    + " (buyer_id=? OR seller_id=?)",
                                "media" + name,
                                subject.userId(),
                                subject.userId());
                        var rows = statement.executeQuery()) {
                      if (rows.next()) return true;
                    }
                  return false;
                });
    var path = app.uploads().resolve(name.substring(1));
    if (!visible || !Files.isRegularFile(path)) throw new BusinessException(404, "图片暂时找不到了。");
    response.setContentType("image/png");
    response.setContentLengthLong(Files.size(path));
    Files.copy(path, response.getOutputStream());
  }
}
