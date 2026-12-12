package campusloop.authorization;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// 范围策略同时提供逐对象判断与参数化SQL；组合只来自同一权限的授权。
public final class ScopePolicies {
  public record Columns(String owner, String otherParty, String campus, String item) {}

  public record Predicate(String sql, List<Object> parameters) {}

  public interface ScopePolicy {
    boolean allows(AccessSubject subject, AccessTarget target, Grant grant, Set<String> campuses);

    Predicate sql(AccessSubject subject, Grant grant, Set<String> campuses, Columns columns);
  }

  private static final ScopePolicy OWN =
      new ScopePolicy() {
        @Override
        public boolean allows(
            AccessSubject subject, AccessTarget target, Grant grant, Set<String> campuses) {
          return target.owner() == subject.userId() || target.otherParty() == subject.userId();
        }

        @Override
        public Predicate sql(AccessSubject subject, Grant grant, Set<String> campuses, Columns c) {
          return c.otherParty() == null
              ? new Predicate(c.owner() + "=?", List.of(subject.userId()))
              : new Predicate(
                  "(" + c.owner() + "=? OR " + c.otherParty() + "=?)",
                  List.of(subject.userId(), subject.userId()));
        }
      };
  private static final ScopePolicy CAMPUS =
      new ScopePolicy() {
        @Override
        public boolean allows(
            AccessSubject subject, AccessTarget target, Grant grant, Set<String> campuses) {
          return campuses.contains(target.campus());
        }

        @Override
        public Predicate sql(AccessSubject subject, Grant grant, Set<String> campuses, Columns c) {
          if (c.campus() == null || campuses.isEmpty()) return new Predicate("FALSE", List.of());
          List<Object> parameters = new ArrayList<>(campuses.stream().sorted().toList());
          return new Predicate(
              c.campus()
                  + " IN ("
                  + String.join(",", java.util.Collections.nCopies(parameters.size(), "?"))
                  + ")",
              List.copyOf(parameters));
        }
      };
  private static final ScopePolicy ITEM =
      new ScopePolicy() {
        @Override
        public boolean allows(
            AccessSubject subject, AccessTarget target, Grant grant, Set<String> campuses) {
          return target.itemId() == Long.parseLong(grant.reference());
        }

        @Override
        public Predicate sql(AccessSubject subject, Grant grant, Set<String> campuses, Columns c) {
          return c.item() == null
              ? new Predicate("FALSE", List.of())
              : new Predicate(c.item() + "=?", List.of(Long.parseLong(grant.reference())));
        }
      };
  private static final ScopePolicy ALL =
      new ScopePolicy() {
        @Override
        public boolean allows(
            AccessSubject subject, AccessTarget target, Grant grant, Set<String> campuses) {
          return true;
        }

        @Override
        public Predicate sql(AccessSubject subject, Grant grant, Set<String> campuses, Columns c) {
          return new Predicate("TRUE", List.of());
        }
      };

  private ScopePolicies() {}

  public static ScopePolicy forGrant(Grant grant) {
    return switch (grant.scope()) {
      case "OWN" -> OWN;
      case "CAMPUS" -> CAMPUS;
      case "ITEM" -> ITEM;
      default -> ALL;
    };
  }

  // 同一权限的多个范围按并集合并；列表SQL与逐对象判断采用相同的范围语义。
  // 同一权限下多条有效授予取并集，查询参数与占位条件一起返回。
  public static Predicate union(
      PolicyState state, AccessSubject subject, Permission permission, Columns columns) {
    List<String> predicates = new ArrayList<>();
    List<Object> parameters = new ArrayList<>();
    Set<String> campuses = state.campuses().getOrDefault(subject.userId(), Set.of());
    for (Grant grant : state.matching(subject, permission)) {
      Predicate predicate = forGrant(grant).sql(subject, grant, campuses, columns);
      predicates.add("(" + predicate.sql() + ")");
      parameters.addAll(predicate.parameters());
    }
    return new Predicate(
        predicates.isEmpty() ? "FALSE" : "(" + String.join(" OR ", predicates) + ")",
        List.copyOf(parameters));
  }
}
