package campusloop.api;

import campusloop.application.BusinessException;
import campusloop.application.ConversationService;
import campusloop.application.TradeCredit;
import campusloop.domain.UserAccount;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.ConversationRepository;
import campusloop.persistence.FeedbackRepository;
import campusloop.persistence.MemberRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class CommunityController {
  private final CurrentActor actors;
  private final CatalogRepository catalog;
  private final PresenceRegistry presence;
  private final ConversationRepository conversations;
  private final ConversationService messages;
  private final ListingMedia media;
  private final FeedbackRepository feedback;
  private final MemberRepository members;
  private final MemberFeed feed;
  private final TradeCredit credit;

  CommunityController(CurrentActor actors, CatalogRepository catalog, PresenceRegistry presence,
      ConversationRepository conversations, ConversationService messages, ListingMedia media,
      FeedbackRepository feedback, MemberRepository members, MemberFeed feed, TradeCredit credit) {
    this.actors = actors;
    this.catalog = catalog;
    this.presence = presence;
    this.conversations = conversations;
    this.messages = messages;
    this.media = media;
    this.feedback = feedback;
    this.members = members;
    this.feed = feed;
    this.credit = credit;
  }

  @GetMapping(value = "/api/me/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  // 按当前会话建立推送连接，事件仅作为客户端读取最新数据的信号。
  ResponseEntity<SseEmitter> events(Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
        .body(feed.open(actor.userId(), request.getSession(false).getId()));
  }

  @PostMapping("/api/session/activity")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  // 心跳携带标签页标识和递增序号，用于处理关闭信号与迟到心跳的先后关系。
  void activity(@Valid @RequestBody Activity signal, Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    presence.pulse(request.getSession(false).getId(), signal.tab(), actor.userId(), signal.sequence(), signal.active());
  }

  @GetMapping({"/api/work/presence", "/api/market/presence"})
  Map<String, Long> total(Authentication authentication, HttpServletRequest request) {
    actors.subject(authentication, request);
    return Map.of("total", presence.total());
  }

  @GetMapping("/api/members/{id}")
  Profile profile(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
    var viewer = actors.subject(authentication, request);
    var user = publicMember(id);
    var favorite = catalog.favoriteIds(viewer);
    var items = catalog.publicBySeller(id, viewer.userId()).stream()
        .map(item -> ListingViews.Card.from(item, favorite.contains(item.id()))).toList();
    return new Profile(user.name(), user.getInitial(), user.color(), user.campus(),
        (String) members.profile(id).get("bio"), presence.status(id), items, credit.forMember(id));
  }

  @GetMapping("/api/members/{id}/feedback")
  Map<String, Object> feedback(@PathVariable long id, @RequestParam(defaultValue = "1") int page,
      Authentication auth, HttpServletRequest request) {
    actors.subject(auth, request);
    return feedback.seller(publicMember(id).id(), page);
  }

  @GetMapping("/api/members/{id}/presence")
  PresenceRegistry.Status memberPresence(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
    actors.subject(authentication, request);
    return presence.status(publicMember(id).id());
  }

  private UserAccount publicMember(long id) {
    var user = catalog.user(id);
    if (!user.isStudent() || !user.enabled()) throw new BusinessException(404, "这个主页暂时找不到了。");
    return user;
  }

  @GetMapping("/api/conversations")
  Map<String, Object> inbox(@RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean unread,
      Authentication authentication, HttpServletRequest request) {
    return conversations.list(actors.subject(authentication, request), page, q, unread);
  }

  @GetMapping("/api/me/unread")
  Map<String, Boolean> unread(Authentication authentication, HttpServletRequest request) {
    return Map.of("unread", conversations.hasUnread(actors.subject(authentication, request)));
  }

  @GetMapping("/api/conversations/{id}")
  // 同一入口支持首次读取、历史翻页和增量更新，前端按当前游标选择一种方式。
  Map<String, Object> thread(@PathVariable long id, @RequestParam(required = false) Long before,
      @RequestParam(required = false) Long after,
      Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    if (after != null && before != null) throw new BusinessException(400, "请选择向前或向后读取消息。");
    if (after != null) return conversations.changes(actor, id, after);
    var info = conversations.thread(actor, id, before);
    return withPresence(info);
  }

  @GetMapping("/api/conversations/{id}/cover")
  ResponseEntity<Resource> cover(@PathVariable long id, Authentication auth, HttpServletRequest request) {
    // 商品下架后，会话参与人仍可读取属于该会话的封面快照。
    var result = conversations.thread(actors.subject(auth, request), id, null);
    String path = (String) result.get("image");
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(path.endsWith(".jpg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG).body(media.find(path));
  }

  @GetMapping("/api/conversations/context")
  Map<String, Object> context(@RequestParam long sourceId, @RequestParam(defaultValue = "listing") String source,
      Authentication authentication, HttpServletRequest request) {
    return withPresence(conversations.context(actors.subject(authentication, request), sourceId, fromOrder(source)));
  }

  @PostMapping("/api/conversations")
  ConversationService.Receipt start(@RequestBody Start command, Authentication authentication, HttpServletRequest request) {
    var receipt = messages.open(actors.subject(authentication, request), command.sourceId(), fromOrder(command.source()),
        command.body(), command.key());
    feed.changed("conversation", receipt.thread());
    return receipt;
  }

  @PostMapping("/api/conversations/{id}/messages")
  ConversationService.Receipt send(@PathVariable long id, @RequestBody Message command,
      Authentication authentication, HttpServletRequest request) {
    var receipt = messages.send(actors.subject(authentication, request), id, command.body(), command.key());
    feed.changed("conversation", receipt.thread());
    return receipt;
  }

  @PostMapping(value = "/api/conversations/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  // 首条消息可携带附件，仍按商品或订单上下文建立会话。
  ConversationService.Receipt startAttachment(@RequestParam String source, @RequestParam long sourceId,
      @RequestParam String key, @RequestParam MultipartFile photo,
      Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    var receipt = messages.openAttachment(actor, sourceId, fromOrder(source), media.chatAttachment(photo), key);
    feed.changed("conversation", receipt.thread());
    return receipt;
  }

  @PostMapping(value = "/api/conversations/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  ConversationService.Receipt sendAttachment(@PathVariable long id, @RequestParam String key, @RequestParam MultipartFile photo,
      Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    var receipt = messages.sendAttachment(actor, id, media.chatAttachment(photo), key);
    feed.changed("conversation", receipt.thread());
    return receipt;
  }

  @GetMapping("/api/conversations/{id}/attachments/{sequence}")
  // 媒体字节通过消息参与者校验后才返回，撤回后普通读取也随之关闭。
  ResponseEntity<Resource> attachment(@PathVariable long id, @PathVariable long sequence,
      Authentication authentication, HttpServletRequest request) {
    var file = conversations.attachment(actors.subject(authentication, request), id, sequence);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(file.type()))
        .body(new ByteArrayResource(file.bytes()));
  }

  @PostMapping("/api/conversations/{id}/messages/{sequence}/retract")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void retract(@PathVariable long id, @PathVariable long sequence,
      Authentication authentication, HttpServletRequest request) {
    messages.retract(actors.subject(authentication, request), id, sequence);
    feed.changed("conversation", id);
  }

  @GetMapping("/api/conversations/{id}/messages/{sequence}/draft")
  // 撤回文字的临时编辑稿单独读取，并设置禁止缓存。
  ResponseEntity<Map<String, String>> retractedDraft(@PathVariable long id, @PathVariable long sequence,
      Authentication authentication, HttpServletRequest request) {
    String text = conversations.retractedDraft(actors.subject(authentication, request), id, sequence);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("body", text));
  }

  @PostMapping("/api/conversations/{id}/read")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void read(@PathVariable long id, @RequestBody Read command, Authentication authentication, HttpServletRequest request) {
    messages.read(actors.subject(authentication, request), id, command.through());
    feed.changed("conversation", id);
  }

  @PostMapping("/api/conversations/delete")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  // 前端传入选择时看到的消息序号，服务端据此删除本方可见的历史。
  void delete(@Valid @RequestBody Delete command, Authentication auth, HttpServletRequest request) {
    messages.delete(actors.subject(auth, request), command.selection());
    command.selection().keySet().forEach(id -> feed.changed("conversation", id));
  }

  private Map<String, Object> withPresence(Map<String, Object> info) {
    if (!(info.get("peerId") instanceof Number id)) return info;
    var peer = catalog.user(id.longValue());
    var result = new LinkedHashMap<>(info);
    if (peer.isStudent() && peer.enabled()) result.put("presence", presence.status(peer.id()));
    return result;
  }

  private static boolean fromOrder(String source) {
    if ("order".equals(source)) return true;
    if ("listing".equals(source)) return false;
    throw new BusinessException(400, "请选择有效的咨询来源。");
  }

  record Profile(String name, String initial, String color, String campus, String bio, PresenceRegistry.Status presence,
                 List<ListingViews.Card> items, TradeCredit.View credit) {}
  record Activity(@NotNull @Pattern(regexp = "[a-f0-9]{32}") String tab, @Positive long sequence,
      @NotNull Boolean active) {}
  record Start(String source, long sourceId, String body, String key) {}
  record Message(String body, String key) {}
  record Read(long through) {}
  record Delete(@NotEmpty @Size(max = 20) Map<@Positive Long, @NotNull @Positive Long> selection) {}
}
