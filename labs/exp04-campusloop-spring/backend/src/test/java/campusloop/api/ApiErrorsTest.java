package campusloop.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import campusloop.persistence.TransactionFailure;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

// 用独立 MVC 测试控制器验证错误映射，避免把内部异常细节暴露给 API 调用方。
class ApiErrorsTest {
  private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailingController())
      .setControllerAdvice(new ApiErrors(null, null)).addFilters(new RequestTrace()).build();

  @Test
  void distinguishesConfirmedRollbackFromUnknownResult() throws Exception {
    mvc.perform(get("/failure/rollback"))
        .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("TEMPORARY_FAILURE"));
    mvc.perform(get("/failure/unknown"))
        .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("RESULT_UNKNOWN"));
  }

  @Test
  void hidesImplementationDetailsAndCorrelatesRequestId() throws Exception {
    var response = mvc.perform(get("/failure/unexpected"))
        .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andReturn().getResponse();
    assertThat(response.getContentAsString()).contains(response.getHeader("X-Request-Id"))
        .doesNotContain("private diagnostic marker");
  }

  @Test
  void preservesFrameworkStatusAndAllowedMethods() throws Exception {
    mvc.perform(post("/failure/unexpected"))
        .andExpect(status().isMethodNotAllowed()).andExpect(header().string("Allow", "GET"))
        .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
  }

  @Profile("api-errors-test-controller")
  @RestController
  static class FailingController {
    @GetMapping("/failure/{scenario}")
    void fail(@PathVariable("scenario") String scenario) {
      switch (scenario) {
        case "rollback" -> throw new TransactionFailure(TransactionFailure.Outcome.ROLLED_BACK,
            new SQLTransientException("private diagnostic marker"));
        case "unknown" -> throw new TransactionFailure(TransactionFailure.Outcome.UNKNOWN,
            new SQLException("private diagnostic marker"));
        default -> throw new IllegalStateException("private diagnostic marker");
      }
    }
  }
}
