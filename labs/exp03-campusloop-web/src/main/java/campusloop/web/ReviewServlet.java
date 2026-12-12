package campusloop.web;

import campusloop.application.BusinessException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

// 审核先完整查看内容，再以明确版本提交结果和修改建议。
public final class ReviewServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doGet(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var subject = Requests.subject(request);
    Requests.app(request)
        .access()
        .require(
            subject,
            campusloop.authorization.Permission.REVIEW_READ,
            campusloop.authorization.AccessTarget.entryPoint());
    if (!Requests.text(request, "id").isEmpty()) {
      var app = Requests.app(request);
      var listing = app.catalog().get(Requests.number(request, "id"));
      app.access()
          .require(
              subject,
              campusloop.authorization.Permission.REVIEW_READ,
              campusloop.authorization.AccessTarget.listing(listing));
      request.setAttribute("listing", listing);
      request.setAttribute("galleryImages", app.catalog().detail(listing.id(), subject).images());
      request.setAttribute("history", app.members().history(listing.id(), subject));
      request.setAttribute(
          "canReviewThis",
          app.access()
                  .capabilities(subject, campusloop.authorization.AccessTarget.listing(listing))
                  .get("review:write")
              && listing.sellerId() != actor.id());
      Requests.page(request, response, "review-detail", "review");
    } else {
      String campus = Requests.text(request, "campus");
      var page =
          Requests.app(request).catalog().pending(subject, Requests.pageNumber(request), campus);
      request.setAttribute("reviewCampus", campus);
      request.setAttribute("reviewListings", page.get("items"));
      request.setAttribute("reviewPage", page);
      Requests.page(request, response, "review", "review");
    }
  }

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    var subject = Requests.subject(request);
    long id = Requests.number(request, "id");
    try {
      Requests.app(request)
          .listingService()
          .review(
              subject,
              id,
              Requests.version(request, "version"),
              Requests.version(request, "contentVersion"),
              Requests.text(request, "decision"),
              Requests.text(request, "reason"));
      Requests.flash(request, "审核结果与处理说明已保存");
      Requests.redirect(request, response, "/review");
    } catch (BusinessException error) {
      if (error instanceof campusloop.authorization.AccessDenied) throw error;
      response.setStatus(error.getStatus());
      request.setAttribute("formError", error.getMessage());
      doGet(request, response);
    }
  }
}
