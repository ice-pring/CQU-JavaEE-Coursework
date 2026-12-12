package labgate.auth;

import labgate.domain.*;

/** 策略模式：独立计算各类数据范围，并按同一权限合并匹配结果。 */
public interface ScopePolicy {
  boolean accepts(PolicyState policy, Session session, Grant grant, Target target);
}
