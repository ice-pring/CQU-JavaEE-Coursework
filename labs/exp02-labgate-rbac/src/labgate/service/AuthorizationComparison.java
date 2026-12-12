package labgate.service;

import labgate.auth.Decision;
import labgate.domain.Target;
import labgate.domain.User;

/** 同一份策略快照、同一个目标；比较不创建被比较用户的实际登录会话。 */
public record AuthorizationComparison(
    long revision,
    String permission,
    Target target,
    User left,
    User right,
    Decision leftDecision,
    Decision rightDecision) {}
