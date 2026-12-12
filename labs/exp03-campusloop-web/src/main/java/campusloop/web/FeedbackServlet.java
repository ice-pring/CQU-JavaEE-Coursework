package campusloop.web;

import campusloop.application.BusinessException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

// 评价沿订单入口填写，服务层复核成交、买家与单笔唯一性。
public final class FeedbackServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;

  @Override
  protected void doPost(HttpServletRequest request, HttpServletResponse response)
      throws ServletException, IOException {
    var actor = Requests.actor(request);
    long order = Requests.number(request, "orderId");
    try {
      int rating;
      try {
        rating = Integer.parseInt(Requests.text(request, "rating"));
      } catch (NumberFormatException error) {
        throw new BusinessException(422, "请选择1—5星评分。");
      }
      Requests.app(request)
          .feedbackService()
          .submit(Requests.subject(request), order, rating, Requests.text(request, "content"));
      Requests.flash(request, "评价已发布，谢谢你认真分享这次交接体验");
      Requests.redirect(request, response, "/orders?id=" + order);
    } catch (BusinessException error) {
      if (error.getStatus() == 403 || error.getStatus() == 404) throw error;
      response.setStatus(error.getStatus());
      request.setAttribute("feedbackError", error.getMessage());
      // 直接装载订单详情以保留表单，避免POST转发到GET控制器再次按POST处理。
      OrderServlet.detail(request, response, order);
    }
  }
}
