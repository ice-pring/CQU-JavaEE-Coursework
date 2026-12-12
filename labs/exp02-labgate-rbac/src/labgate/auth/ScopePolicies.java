package labgate.auth;

import java.util.*;
import labgate.domain.*;

public final class ScopePolicies {
  private ScopePolicies() {}

  public static final class Own implements ScopePolicy {
    public boolean accepts(PolicyState p, Session s, Grant g, Target t) {
      return s.userId().equals(t.ownerId());
    }
  }

  public static final class Laboratory implements ScopePolicy {
    public boolean accepts(PolicyState p, Session s, Grant g, Target t) {
      return p.managedLabs().getOrDefault(s.userId(), Set.of()).contains(t.labId());
    }
  }

  public static final class All implements ScopePolicy {
    public boolean accepts(PolicyState p, Session s, Grant g, Target t) {
      return true;
    }
  }

  public static final class SpecificAsset implements ScopePolicy {
    public boolean accepts(PolicyState p, Session s, Grant g, Target t) {
      return !t.assetId().isEmpty() && g.assetId().equals(t.assetId());
    }
  }

  private static final Map<Scope, ScopePolicy> POLICIES =
      Map.of(
          Scope.OWN,
          new Own(),
          Scope.LAB,
          new Laboratory(),
          Scope.ALL,
          new All(),
          Scope.ASSET,
          new SpecificAsset());

  public static boolean accepts(PolicyState p, Session s, Grant g, Target t) {
    return POLICIES.get(g.scope()).accepts(p, s, g, t);
  }
}
