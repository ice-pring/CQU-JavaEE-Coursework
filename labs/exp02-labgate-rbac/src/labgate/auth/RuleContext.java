package labgate.auth;

import java.util.*;
import labgate.domain.*;

/** 保存本次授权判定的会话、目标、结果和规则执行轨迹。 */
public final class RuleContext {
  public final PolicyState policy;
  public final Session session;
  public final String permission;
  public final Target target;
  public final List<String> trace = new ArrayList<>();
  public String code = "ALLOW", reason = "规则全部满足";

  public RuleContext(PolicyState p, Session s, String permission, Target target) {
    this.policy = p;
    this.session = s;
    this.permission = permission;
    this.target = target;
  }

  public boolean reject(String code, String reason) {
    this.code = code;
    this.reason = reason;
    trace.add("拒绝 · " + reason);
    return false;
  }

  public void passed(String value) {
    trace.add("通过 · " + value);
  }
}
