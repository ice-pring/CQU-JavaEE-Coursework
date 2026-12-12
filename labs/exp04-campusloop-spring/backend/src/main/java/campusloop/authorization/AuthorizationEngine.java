package campusloop.authorization;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// 无数据库副作用的责任链；预演、页面能力与真实写入使用同一引擎。
public final class AuthorizationEngine {
  public record Decision(boolean allowed, long revision, String reason, List<String> trace) {}

  private static final class Context {
    final PolicyState policy;
    final AccessSubject subject;
    final Permission permission;
    final AccessTarget target;
    final List<String> trace = new ArrayList<>();
    String reason = "授权通过";

    Context(PolicyState p, AccessSubject s, Permission permission, AccessTarget t) {
      policy = p;
      subject = s;
      this.permission = permission;
      target = t;
    }

    boolean step(boolean allowed, String passed, String denied) {
      reason = allowed ? "授权通过" : denied;
      trace.add((allowed ? "通过：" : "拒绝：") + (allowed ? passed : denied));
      return allowed;
    }
  }

  private abstract static class Rule {
    private Rule next;

    final Rule then(Rule rule) {
      next = rule;
      return rule;
    }

    // 责任链在首个拒绝点短路，已执行规则的轨迹保留给页面诊断和审计。
    final boolean evaluate(Context c) {
      return check(c) && (next == null || next.evaluate(c));
    }

    abstract boolean check(Context c);
  }

  private static final class AccountRule extends Rule {
    @Override
    boolean check(Context c) {
      var user = c.policy.users().get(c.subject.userId());
      if (!c.step(user != null && user.enabled(), "账号处于启用状态", "当前账号已停用或不存在。")) return false;
      // 账号用途是稳定的业务边界；策略调整只能在该边界内细化授权。
      boolean purpose =
          switch (c.permission) {
            case REVIEW_READ, REVIEW_WRITE -> !user.isStudent();
            case IAM, ACCOUNT, AUDIT, SYSTEM_READ, SYSTEM_OPERATE -> "ADMIN".equals(user.kind());
            case ORDER_READ, REPORT_MANAGE, REPORT_EXPORT, LISTING_READ ->
                user.isStudent() || "ADMIN".equals(user.kind());
            default -> user.isStudent();
          };
      if (!c.step(purpose, "账号用途符合当前操作", "请使用具有相应用途的校园账号或工作账号。")) return false;
      return c.step(
          !user.frozen()
              || (c.permission != Permission.LISTING_PUBLISH
                  && c.permission != Permission.ORDER_CREATE),
          "交易资格符合当前动作",
          "当前账号暂停新增交易，可继续处理已有订单。");
    }
  }

  private static final class RoleRule extends Rule {
    @Override
    boolean check(Context c) {
      Set<String> roles = c.policy.effective(c.subject);
      return c.step(
          !roles.isEmpty(),
          "有效角色：" + String.join("、", roles.stream().sorted().toList()),
          "当前激活角色未提供有效授权，可在我的权限中重新选择。");
    }
  }

  private static final class PermissionRule extends Rule {
    @Override
    boolean check(Context c) {
      return c.step(
          !c.policy.matching(c.subject, c.permission).isEmpty(),
          "具备“" + c.permission.getLabel() + "”权限",
          "当前角色没有“" + c.permission.getLabel() + "”权限。");
    }
  }

  private static final class KindRule extends Rule {
    @Override
    boolean check(Context c) {
      return c.step(
          c.target.entry() || c.permission.kind().equals(c.target.kind()),
          "权限目标类型匹配",
          "权限与当前目标类型不匹配。");
    }
  }

  private static final class ScopeRule extends Rule {
    @Override
    boolean check(Context c) {
      // 入口判定用于显示菜单，资源范围需要订单或商品等具体对象才能计算。
      if (c.target.entry()) return c.step(true, "已核对入口能力；具体数据继续按对象判定", "");
      var campuses = c.policy.campuses().getOrDefault(c.subject.userId(), Set.of());
      var matched =
          c.policy.matching(c.subject, c.permission).stream()
              .filter(
                  grant ->
                      ScopePolicies.forGrant(grant).allows(c.subject, c.target, grant, campuses))
              .findFirst();
      return c.step(
          matched.isPresent(),
          matched.map(grant -> "范围命中：" + grant.role() + " / " + grant.getScopeLabel()).orElse(""),
          "当前目标超出已授权的数据范围。");
    }
  }

  private static final class RelationRule extends Rule {
    @Override
    boolean check(Context c) {
      if (c.target.entry()) return true;
      boolean own = c.target.owner() == c.subject.userId(),
          other = c.target.otherParty() == c.subject.userId();
      boolean allowed =
          switch (c.permission) {
            case LISTING_PUBLISH,
                    LISTING_EDIT,
                    PERSONAL,
                    REPORT_MANAGE,
                    CONVERSATION_READ,
                    CONVERSATION_SEND ->
                own;
            case REVIEW_WRITE -> !own;
            case ORDER_CREATE -> own && !other;
            case ORDER_ACCEPT, ORDER_HANDOVER -> other;
            case ORDER_CONFIRM -> own;
            case ORDER_CANCEL, FEEDBACK -> own || other;
            default -> true;
          };
      return c.step(
          allowed,
          "对象参与身份符合当前动作",
          c.permission == Permission.REVIEW_WRITE ? "本人发布的商品须由另一位审核员处理。" : "当前对象的参与身份不允许执行此动作。");
    }
  }

  private final Rule first = new AccountRule();

  public AuthorizationEngine() {
    first
        .then(new RoleRule())
        .then(new PermissionRule())
        .then(new KindRule())
        .then(new ScopeRule())
        .then(new RelationRule());
  }

  // 一条上下文沿责任链传递，返回结论、策略版本和经过的检查步骤。
  public Decision decide(
      PolicyState policy, AccessSubject subject, Permission permission, AccessTarget target) {
    Context context = new Context(policy, subject, permission, target);
    boolean allowed = first.evaluate(context);
    return new Decision(allowed, policy.revision(), context.reason, List.copyOf(context.trace));
  }
}
