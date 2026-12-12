package campusloop.api;

import campusloop.application.BusinessException;
import campusloop.application.PickupCodes;
import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessDenied;
import campusloop.persistence.TransactionFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
class ApiErrors {
  private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);
  private final AccessControl access;
  private final CurrentActor actors;

  ApiErrors(AccessControl access, CurrentActor actors) { this.access = access; this.actors = actors; }

  @ExceptionHandler(BusinessException.class)
  ResponseEntity<ApiError> business(BusinessException error, Authentication authentication,
      HttpServletRequest request) {
    if (error instanceof AccessDenied denial && authentication != null) {
      try {
        // 鉴权已拒绝原事务，审计用新的事务记录拒绝轨迹。
        access.denied(actors.subject(authentication, request), denial);
      } catch (RuntimeException failure) {
        LOG.warn("拒绝审计写入失败 {}", RequestTrace.id(request), failure);
      }
    }
    String code = error instanceof PickupCodes.Rejected rejection ? rejection.code() : switch (error.getStatus()) {
      case 401 -> "LOGIN_REQUIRED";
      case 403 -> "ACCESS_DENIED";
      case 404 -> "NOT_FOUND";
      case 409 -> "STATE_CONFLICT";
      case 413 -> "UPLOAD_LIMIT";
      case 422 -> "VALIDATION_FAILED";
      case 503 -> "TEMPORARY_FAILURE";
      default -> "INVALID_REQUEST";
    };
    return ResponseEntity.status(error.getStatus())
        .body(new ApiError(code, error.getMessage(), error.getField(), RequestTrace.id(request)));
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ApiError> invalidField(MethodArgumentNotValidException error, HttpServletRequest request) {
    var field = error.getBindingResult().getFieldError();
    if (field == null) {
      return ResponseEntity.unprocessableEntity().body(
          ApiError.of(request, "VALIDATION_FAILED", "请求未通过校验，请核对输入内容。"));
    }
    return ResponseEntity.unprocessableEntity().body(
        new ApiError("VALIDATION_FAILED", field.getDefaultMessage(), field.getField(), RequestTrace.id(request)));
  }

  @ExceptionHandler({MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class,
      MissingServletRequestPartException.class})
  ResponseEntity<ApiError> invalid(HttpServletRequest request) {
    return ResponseEntity.badRequest().body(ApiError.of(request, "INVALID_REQUEST", "请求格式不正确，请核对后重试。"));
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<ApiError> uploadLimit(HttpServletRequest request) {
    return ResponseEntity.status(413).body(ApiError.of(request, "UPLOAD_LIMIT", "单张图片最多5MiB，整次上传最多32MiB。"));
  }

  @ExceptionHandler(TransactionFailure.class)
  ResponseEntity<ApiError> transaction(TransactionFailure error, HttpServletRequest request) {
    String trace = RequestTrace.id(request);
    // 事务尚未开始或已确认回滚，且遇到临时故障时，才提示稍后重试。
    if (error.retryable()) {
      LOG.warn("事务暂时不可用 requestId={} outcome={}", trace, error.outcome(), error);
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(
          ApiError.of(request, "TEMPORARY_FAILURE", "服务暂时繁忙，请稍后重试。"));
    }

    // 提交或回滚结果未能确认时，由客户端先核对业务状态。
    LOG.error("事务执行失败 requestId={} outcome={}", trace, error.outcome(), error);
    if (error.outcome() == TransactionFailure.Outcome.UNKNOWN) {
      return ResponseEntity.internalServerError().body(
          ApiError.of(request, "RESULT_UNKNOWN", "提交结果暂未确认，请先查看最新记录。"));
    }
    return internalError(request);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ApiError> unexpected(Exception error, HttpServletRequest request, HttpServletResponse response) {
    // 流式响应开始后已无法写入另一份响应体。
    if (response.isCommitted()) return null;
    if (error instanceof ErrorResponse framework && framework.getStatusCode().is4xxClientError()) {
      // 保留框架约定的协议头，例如405响应中的Allow，正文统一为本项目的错误格式。
      int status = framework.getStatusCode().value();
      var description = switch (status) {
        case 404 -> ApiError.of(request, "NOT_FOUND", "没有找到请求的资源。");
        case 405 -> ApiError.of(request, "METHOD_NOT_ALLOWED", "该地址不支持此请求方法。");
        case 415 -> ApiError.of(request, "UNSUPPORTED_MEDIA_TYPE", "该请求的内容格式不受支持。");
        default -> ApiError.of(request, "INVALID_REQUEST", "请求无法处理，请核对后重试。");
      };
      return ResponseEntity.status(status).headers(framework.getHeaders()).body(description);
    }
    LOG.error("请求处理失败 requestId={}", RequestTrace.id(request), error);
    if (error instanceof ErrorResponse framework && framework.getStatusCode().value() == 503) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).headers(framework.getHeaders()).body(
          ApiError.of(request, "TEMPORARY_FAILURE", "服务暂时不可用，请稍后重试。"));
    }
    return internalError(request);
  }

  private ResponseEntity<ApiError> internalError(HttpServletRequest request) {
    return ResponseEntity.internalServerError().body(
        ApiError.of(request, "INTERNAL_ERROR", "服务暂时无法完成请求，请稍后重试。"));
  }
}
