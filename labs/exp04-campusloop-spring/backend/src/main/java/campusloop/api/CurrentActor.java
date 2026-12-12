package campusloop.api;

import campusloop.application.BusinessException;
import campusloop.authorization.AccessSubject;
import campusloop.domain.UserAccount;
import campusloop.persistence.CatalogRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
class CurrentActor {
  private final CatalogRepository catalog;

  CurrentActor(CatalogRepository catalog) { this.catalog = catalog; }

  UserAccount available(long id) {
    var user = catalog.user(id);
    if (!user.enabled()) throw new BusinessException(403, "当前账号已停用，请联系管理员。");
    return user;
  }

  AccessSubject subject(Authentication authentication, HttpServletRequest request) {
    if (authentication == null || !(authentication.getPrincipal() instanceof Long id))
      throw new BusinessException(401, "请先登录。");
    // 账号停用和权限变更应影响已有会话，业务层按当前数据库策略授权。
    available(id);
    return new AccessSubject(id, Set.of(), true, RequestTrace.id(request));
  }
}
