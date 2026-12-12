package labgate.service;

import java.util.logging.*;
import labgate.auth.*;
import labgate.core.*;
import labgate.db.*;
import labgate.domain.*;

/** 受保护应用服务共用入口；成功审计和业务同事务，失败记录在回滚之后写入。 */
public final class AccessGateway {
  private final Database db;
  private final AuthorizationEngine engine;
  private final Audit audit;

  public AccessGateway(Database d, AuthorizationEngine e, Audit a) {
    db = d;
    engine = e;
    audit = a;
  }

  public <T> T execute(
      Session actor,
      String permission,
      String description,
      SqlWork<Target> target,
      TransactionalAction<T> work) {
    String request = Ids.next("Q");
    AuthorizedActionProxy<T> proxy =
        new AuthorizedActionProxy<>(engine, actor, permission, target, work);
    try {
      T result =
          db.tx(
              c -> {
                T value = proxy.run(c);
                audit.append(
                    c,
                    actor.userId(),
                    permission,
                    description,
                    "SUCCESS",
                    "完成",
                    request,
                    proxy.evidence());
                return value;
              });
      AppLog.LOGGER.info(
          "request="
              + request
              + " actor="
              + actor.userId()
              + " action="
              + permission
              + " outcome=SUCCESS");
      return result;
    } catch (RuntimeException error) {
      String code = error instanceof AppException a ? a.code() : "INTERNAL";
      boolean denied =
          java.util.Set.of(
                  "ACCOUNT_DISABLED",
                  "NO_ACTIVE_ROLE",
                  "ROLE_CONFLICT",
                  "MISSING_PERMISSION",
                  "OUT_OF_SCOPE",
                  "SELF_APPROVAL",
                  "WRONG_TARGET_KIND")
              .contains(code);
      String outcome =
          error instanceof TransactionFailure t && t.outcome() == TransactionFailure.Outcome.UNKNOWN
              ? "UNKNOWN"
              : denied ? "DENIED" : "FAILED";
      try {
        db.tx(
            c -> {
              audit.append(
                  c,
                  actor == null ? null : actor.userId(),
                  permission,
                  description,
                  outcome,
                  code + " · " + (error instanceof AppException ? error.getMessage() : "内部执行失败"),
                  request,
                  proxy.evidence());
              return null;
            });
      } catch (RuntimeException auditError) {
        error.addSuppressed(auditError);
      }
      if (error instanceof AppException
          && error.getCause() == null
          && error.getSuppressed().length == 0)
        AppLog.LOGGER.info(
            "request="
                + request
                + " actor="
                + (actor == null ? "anonymous" : actor.userId())
                + " action="
                + permission
                + " outcome="
                + outcome
                + " code="
                + code);
      else
        AppLog.LOGGER.log(
            Level.SEVERE, "Request " + request + " " + permission + " " + code, error);
      if (error instanceof AppException a) throw a.withReference(request);
      throw new AppException("INTERNAL", "操作未能完成，请凭操作编号查询运行日志。", error).withReference(request);
    }
  }

  public <T> T global(
      Session s, String permission, String description, TransactionalAction<T> work) {
    return execute(s, permission, description, c -> Target.global(), work);
  }
}
