package campusloop.api;

import campusloop.application.CampusAccounts;
import campusloop.domain.UserAccount;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {
  private final CampusAccounts accounts;
  private final CurrentActor actors;
  private final CampusLoopSettings settings;
  private final HttpSessionSecurityContextRepository contexts;
  private final SessionAuthenticationStrategy sessions;

  AuthController(CampusAccounts accounts, CurrentActor actors, CampusLoopSettings settings,
      HttpSessionSecurityContextRepository contexts, SessionAuthenticationStrategy sessions) {
    this.accounts = accounts;
    this.actors = actors;
    this.settings = settings;
    this.contexts = contexts;
    this.sessions = sessions;
  }

  // 会话接口同时给出当前身份和 CSRF 请求头信息，前端启动与登录后都可重新读取。
  @GetMapping("/api/session")
  SessionView session(Authentication authentication, CsrfToken csrf) {
    AccountView account = authentication != null && authentication.getPrincipal() instanceof Long id
        ? AccountView.of(actors.available(id)) : null;
    return new SessionView(account, csrf.getToken(), csrf.getHeaderName(), settings.demo());
  }

  @PostMapping("/api/auth/login")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void login(@Valid @RequestBody Login command, HttpServletRequest request, HttpServletResponse response) {
    long id = accounts.login(command.username(), command.password(), "staff".equals(command.portal()));
    authenticate(id, request, response);
  }

  // 激活先核对校园准入信息，再进入与普通登录相同的会话建立流程。
  @PostMapping("/api/auth/activate")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void activate(@Valid @RequestBody Activation command, HttpServletRequest request, HttpServletResponse response) {
    authenticate(accounts.activate(command.number(), command.credential(), command.name(), command.password()), request, response);
  }

  // 先执行会话认证策略，再将通过校验的身份写入会话安全上下文。
  private void authenticate(long id, HttpServletRequest request, HttpServletResponse response) {
    var account = actors.available(id);
    var authentication = UsernamePasswordAuthenticationToken.authenticated(id, null,
        List.of(new SimpleGrantedAuthority("ROLE_" + account.kind())));
    sessions.onAuthentication(authentication, request, response);
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication);
    SecurityContextHolder.setContext(context);
    contexts.saveContext(context, request, response);
  }

  record Login(
      @NotBlank(message = "请输入账号。") @Size(max = 40, message = "账号长度至多40个字符。") String username,
      @NotBlank(message = "请输入密码。") @Size(max = 72, message = "密码长度至多72个字符。") String password,
      @NotBlank(message = "请选择登录入口。") @Pattern(regexp = "campus|staff", message = "请选择有效的登录入口。") String portal) {}

  record Activation(@NotBlank @Size(max = 20) String number, @NotBlank @Size(max = 80) String credential,
                    @NotBlank @Size(max = 20) String name, @NotBlank @Size(max = 72) String password) {}

  record AccountView(long id, String name, String initial, String kind, String role, String campus,
                     String color, boolean frozen) {
    static AccountView of(UserAccount user) {
      return new AccountView(user.id(), user.name(), user.getInitial(), user.kind(), user.getKindLabel(), user.campus(),
          user.color(), user.frozen());
    }
  }

  record SessionView(AccountView account, String csrfToken, String csrfHeader, boolean demo) {}
}
