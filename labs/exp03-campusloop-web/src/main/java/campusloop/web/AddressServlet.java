package campusloop.web;

import campusloop.domain.PostalAddress;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;

// 衔接个人地址维护与交易返回入口，地址归属和默认项约束由地址服务处理。
public final class AddressServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var addresses = Requests.app(request).addressBook().list(Requests.subject(request));
    request.setAttribute(
        "addressReturnTo",
        Requests.text(request, "returnTo").isEmpty() ? "" : Requests.returnPath(request));
    request.setAttribute("addresses", addresses);
    if (!Requests.text(request, "edit").isEmpty()) {
      long id = Requests.number(request, "edit");
      request.setAttribute(
          "editAddress",
          addresses.stream()
              .filter(a -> a.id() == id)
              .findFirst()
              .orElseThrow(() -> new campusloop.application.BusinessException(404, "地址暂时找不到了。")));
    }
    Requests.page(request, response, "addresses", "account");
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var book = Requests.app(request).addressBook();
    var subject = Requests.subject(request);
    long id = Requests.text(request, "id").isEmpty() ? 0 : Requests.number(request, "id");
    int version = id == 0 ? 0 : Requests.version(request, "version");
    String action = Requests.text(request, "action");
    try {
      if ("delete".equals(action)) book.remove(subject, id, version);
      else if ("save".equals(action))
        book.save(
            subject,
            new PostalAddress(
                id,
                subject.userId(),
                Requests.text(request, "recipient"),
                Requests.text(request, "phone"),
                Requests.text(request, "region"),
                Requests.text(request, "detail"),
                "true".equals(Requests.text(request, "preferred")),
                version));
      else throw new campusloop.application.BusinessException(400, "地址操作无效。");
      Requests.flash(request, "地址已更新，已有订单保留原地址快照");
      Requests.redirect(
          request,
          response,
          "save".equals(action) && !Requests.text(request, "returnTo").isEmpty()
              ? Requests.returnPath(request)
              : "/addresses");
    } catch (campusloop.application.BusinessException error) {
      if (!"save".equals(action)) throw error;
      response.setStatus(error.getStatus());
      request.setAttribute("formError", error.getMessage());
      request.setAttribute("addressForm", true);
      request.setAttribute(
          "addressReturnTo",
          Requests.text(request, "returnTo").isEmpty() ? "" : Requests.returnPath(request));
      request.setAttribute("addresses", book.list(subject));
      Requests.page(request, response, "addresses", "account");
    }
  }
}
