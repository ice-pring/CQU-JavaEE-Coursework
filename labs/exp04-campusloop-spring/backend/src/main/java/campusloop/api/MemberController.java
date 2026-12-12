package campusloop.api;

import campusloop.application.AccountService;
import campusloop.application.ListingPreferences;
import campusloop.persistence.MemberRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/me")
class MemberController {
  private final CurrentActor actors;
  private final MemberRepository members;
  private final AccountService accounts;
  private final ListingPreferences preferences;

  MemberController(CurrentActor actors, MemberRepository members, AccountService accounts,
      ListingPreferences preferences) {
    this.actors = actors;
    this.members = members;
    this.accounts = accounts;
    this.preferences = preferences;
  }

  @GetMapping("/home")
  Map<String, Object> home(Authentication auth, HttpServletRequest request) {
    return members.home(actors.subject(auth, request));
  }

  @GetMapping("/profile")
  Map<String, Object> profile(Authentication auth, HttpServletRequest request) {
    return members.profile(actors.subject(auth, request));
  }

  @PutMapping("/profile")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  // 个人资料写入携带页面拿到的版本，旧表单提交时由服务层判断是否已变更。
  void update(@RequestBody ProfileUpdate input, Authentication auth, HttpServletRequest request) {
    accounts.update(actors.subject(auth, request), input.version(), input.name(), input.campus(), input.color(), input.bio());
  }

  @GetMapping("/hidden")
  Map<String, Object> hidden(@RequestParam(defaultValue = "1") int page, Authentication auth, HttpServletRequest request) {
    return preferences.page(actors.subject(auth, request), page);
  }

  @PutMapping("/hidden/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  // 隐藏和恢复属于账号私有的浏览偏好，商品上架状态由商品服务维护。
  void interest(@PathVariable long id, @Valid @RequestBody Interest input, Authentication auth, HttpServletRequest request) {
    preferences.change(actors.subject(auth, request), id, input.hidden());
  }

  record ProfileUpdate(int version, String name, String campus, String color, String bio) {}
  record Interest(@NotNull Boolean hidden) {}
}
