package campusloop.web;

import campusloop.application.BusinessException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;

// 个人中心、发布管理与资料设置的页面入口，业务写入交给独立服务。
public final class MemberServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var app = Requests.app(request);
    switch (request.getServletPath()) {
      case "/mine" -> {
        String status = Requests.text(request, "status");
        if (status.isEmpty()) status = "all";
        request.setAttribute(
            "workspace",
            app.members().mine(Requests.subject(request), status, Requests.pageNumber(request)));
        request.setAttribute("status", status);
        Requests.page(request, response, "mine", "mine");
      }
      case "/settings" -> {
        var profile = app.members().profile(Requests.subject(request));
        request.setAttribute("profileVersion", profile.get("version"));
        request.setAttribute(
            "form",
            Map.of(
                "name",
                actor.name(),
                "campus",
                actor.campus(),
                "color",
                actor.color(),
                "bio",
                profile.get("bio")));
        Requests.page(request, response, "settings", "account");
      }
      default -> {
        request.setAttribute("dashboard", app.members().home(Requests.subject(request)));
        request.setAttribute("profile", app.members().profile(Requests.subject(request)));
        Requests.page(request, response, "account", "account");
      }
    }
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var app = Requests.app(request);
    if ("/mine".equals(request.getServletPath())) {
      var subject = Requests.subject(request);
      long id = Requests.number(request, "id");
      int version = Requests.version(request, "version");
      switch (Requests.text(request, "action")) {
        case "withdraw" -> {
          app.listingService().withdraw(subject, id, version);
          Requests.flash(request, "商品已撤回，可修改后重新提交");
        }
        case "delete" -> {
          app.listingService().delete(subject, id, version);
          Requests.flash(request, "商品已删除");
        }
        default -> throw new BusinessException(400, "请选择有效的管理操作。");
      }
      Requests.redirect(request, response, "/mine?status=WITHDRAWN");
    } else if ("/settings".equals(request.getServletPath())) {
      int version = Requests.version(request, "version");
      Map<String, String> form =
          Map.of(
              "name",
              Requests.text(request, "name"),
              "campus",
              Requests.text(request, "campus"),
              "color",
              Requests.text(request, "color"),
              "bio",
              Requests.text(request, "bio"));
      try {
        app.accounts()
            .update(
                Requests.subject(request),
                version,
                form.get("name"),
                form.get("campus"),
                form.get("color"),
                form.get("bio"));
        Requests.flash(request, "个人资料已更新");
        Requests.redirect(request, response, "/account");
      } catch (BusinessException error) {
        if (error instanceof campusloop.authorization.AccessDenied) throw error;
        response.setStatus(error.getStatus());
        request.setAttribute("formError", error.getMessage());
        request.setAttribute("form", form);
        request.setAttribute("profileVersion", version);
        Requests.page(request, response, "settings", "account");
      }
    } else throw new BusinessException(400, "请选择有效的操作。");
  }
}
