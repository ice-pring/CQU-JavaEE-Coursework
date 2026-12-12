package campusloop.api;

import campusloop.application.CampusAccounts;
import campusloop.application.ListingService;
import campusloop.domain.Listing;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.MemberRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WorkspaceController {
  private final CurrentActor actors;
  private final CatalogRepository catalog;
  private final ListingService listings;
  private final MemberRepository members;
  private final CampusAccounts accounts;
  private final Clock clock;
  private final MemberFeed feed;

  WorkspaceController(CurrentActor actors, CatalogRepository catalog, ListingService listings,
      MemberRepository members, CampusAccounts accounts, Clock clock, MemberFeed feed) {
    this.actors = actors;
    this.catalog = catalog;
    this.listings = listings;
    this.members = members;
    this.accounts = accounts;
    this.clock = clock;
    this.feed = feed;
  }

  @GetMapping("/api/work/reviews")
  // 审核工作台按权限可读的校区和状态取得队列，分页总数与结果使用同一范围。
  ListingViews.Page queue(Authentication authentication, HttpServletRequest request,
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "") String campus) {
    var result = catalog.pending(actors.subject(authentication, request), page, campus);
    var items = ((List<?>) result.get("items")).stream().map(Listing.class::cast)
        .map(item -> ListingViews.Card.from(item, false)).toList();
    return new ListingViews.Page(items, ((Number) result.get("total")).longValue(),
        ((Number) result.get("page")).intValue(), ((Number) result.get("pages")).longValue());
  }

  @PostMapping("/api/work/reviews/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  // 审核提交需要并行核对行版本和内容版本，避免处理已经修改的待审内容。
  void review(@PathVariable long id, @Valid @RequestBody Review command, Authentication authentication,
      HttpServletRequest request) {
    listings.review(actors.subject(authentication, request), id, command.rowVersion(), command.contentVersion(),
        command.decision(), command.reason());
  }

  @GetMapping("/api/work/roster")
  List<Map<String, Object>> roster(Authentication authentication, HttpServletRequest request) {
    return accounts.roster(actors.subject(authentication, request));
  }

  @GetMapping("/api/me/notifications")
  Map<String, Object> notifications(Authentication authentication, HttpServletRequest request,
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "all") String kind,
      @RequestParam(defaultValue = "false") boolean unread) {
    return members.inbox(actors.subject(authentication, request), kind, unread, page);
  }

  @PostMapping("/api/me/notifications/{id}/read")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void read(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    members.readMessage(actor, id);
    feed.inboxChanged(actor.userId());
  }

  @PostMapping("/api/me/notifications/read-all")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  // 只更新当前用户的通知已读状态，再向其打开的页面发出未读变更信号。
  void readAll(Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    members.readAll(actor);
    feed.inboxChanged(actor.userId());
  }

  @PutMapping("/api/me/favorites/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void favorite(@PathVariable long id, @Valid @RequestBody Favorite command, Authentication authentication,
      HttpServletRequest request) {
    members.favorite(actors.subject(authentication, request), id, command.saved(), LocalDateTime.now(clock));
  }

  record Favorite(@NotNull(message = "请选择收藏状态。") Boolean saved) {}

  record Review(@Positive(message = "请选择有效的审核版本。") int rowVersion,
                @Positive(message = "请选择有效的内容版本。") int contentVersion,
                String decision, String reason) {}
}
