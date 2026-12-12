package campusloop.api;

import campusloop.application.BusinessException;
import campusloop.application.CatalogQuery;
import campusloop.application.GalleryUpdate;
import campusloop.application.ListingDraft;
import campusloop.application.ListingService;
import campusloop.application.PageRequest;
import campusloop.domain.Listing;
import campusloop.matching.MatchCriteria;
import campusloop.matching.MatchScore;
import campusloop.matching.MatchScorer;
import campusloop.matching.RankingPolicyFactory;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.MemberRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.IIOException;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class CatalogController {
  private static final Set<String> SORTS = Set.of("latest", "relevance", "price-low", "price-high", "preferred");
  private final CurrentActor actors;
  private final CatalogRepository catalog;
  private final ListingService listings;
  private final ListingMedia media;
  private final MemberRepository members;

  CatalogController(CurrentActor actors, CatalogRepository catalog, ListingService listings, ListingMedia media,
      MemberRepository members) {
    this.actors = actors;
    this.catalog = catalog;
    this.listings = listings;
    this.media = media;
    this.members = members;
  }

  @GetMapping({"/api/listings", "/api/me/listings", "/api/me/favorites"})
  // 先解析集市的可用筛选与排序，再由仓储查询当前账号能浏览的商品。
  ListingViews.Page browse(Authentication authentication, HttpServletRequest request,
      @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String category,
      @RequestParam(defaultValue = "") String campus, @RequestParam(defaultValue = "") String sort,
      @RequestParam(defaultValue = "") String condition, @RequestParam(defaultValue = "") String delivery,
      @RequestParam(required = false) BigDecimal budget, @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int pageSize,
      @RequestParam(defaultValue = "CONDITION_FIRST") String strategy, @RequestParam(defaultValue = "") String pickup) {
    var actor = actors.subject(authentication, request);
    String ordering = sort.isBlank() ? (q.isBlank() ? "latest" : "relevance") : sort;
    if (!SORTS.contains(ordering)) throw new BusinessException(400, "请选择有效的排序方式。");
    var paging = new PageRequest(page, pageSize);
    var query = new CatalogQuery(q, category, campus, budget, condition, ordering, paging,
        request.getServletPath().endsWith("/favorites"), request.getServletPath().equals("/api/me/listings"), delivery);
    boolean ranking = "preferred".equals(ordering);
    var result = catalog.page(query, actor, ranking);
    var items = result.items();
    Map<Long, ListingViews.Score> scores = new LinkedHashMap<>();
    long total = result.total();
    int current = result.page();
    if (ranking) {
      if (pickup.length() > 80) throw new BusinessException(400, "自提地点请控制在80个字以内。");
      var criteria = MatchCriteria.of(budget, category, q, null, false, pickup);
      var policy = preferredPolicy(strategy);
      Map<Long, MatchScore> rankingScores = new HashMap<>();
      for (var item : items) {
        if (item.sellerId() != actor.userId())
          rankingScores.put(item.id(), MatchScorer.score(item, criteria, policy));
      }
      total = rankingScores.size();
      current = paging.current(total);
      items = items.stream().filter(item -> rankingScores.containsKey(item.id()))
          .sorted(Comparator.<Listing, BigDecimal>comparing(item -> rankingScores.get(item.id()).total()).reversed()
              .thenComparingLong(Listing::id))
          .skip(paging.offset(current)).limit(paging.size()).toList();
      for (var item : items) {
        var score = rankingScores.get(item.id());
        Map<String, BigDecimal> components = new LinkedHashMap<>();
        score.displayContributions().forEach((component, value) -> components.put(component.label(), value));
        scores.put(item.id(), new ListingViews.Score(score.totalText(), components, score.breakdownText()));
      }
    }
    var cards = items.stream().map(item -> ListingViews.Card.from(item, result.favorites().contains(item.id()))).toList();
    return new ListingViews.Page(cards, total, current, paging.pages(total), scores);
  }

  private static campusloop.matching.RankingPolicy preferredPolicy(String name) {
    try {
      return RankingPolicyFactory.create(name);
    } catch (IllegalArgumentException failure) {
      throw new BusinessException(400, "请选择有效的偏好排序方式。");
    }
  }

  @GetMapping("/api/me/listing-workspace")
  Map<String, Object> workspace(@RequestParam(defaultValue = "all") String status,
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
      Authentication auth, HttpServletRequest request) {
    var view = new LinkedHashMap<>(members.mine(actors.subject(auth, request), status, new PageRequest(page, pageSize)));
    var entries = (List<?>) view.get("items");
    view.put("items", entries.stream().map(entry -> {
      var values = (Map<?, ?>) entry;
      var item = (Listing) values.get("listing");
      return new Managed(ListingViews.Card.from(item, false), item.rowVersion(),
          Boolean.TRUE.equals(values.get("canEdit")), Boolean.TRUE.equals(values.get("canResubmit")),
          (String) values.get("reason"), (Long) values.get("orderId"));
    }).toList());
    return view;
  }

  @PostMapping("/api/me/listing-workspace/{id}/state")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void state(@PathVariable long id, @RequestBody StateChange input, Authentication auth, HttpServletRequest request) {
    var actor = actors.subject(auth, request);
    switch (input.action() == null ? "" : input.action()) {
      case "withdraw" -> listings.withdraw(actor, id, input.version());
      case "delete" -> listings.delete(actor, id, input.version());
      default -> throw new BusinessException(400, "请选择有效的发布管理操作。");
    }
  }

  @GetMapping("/api/listings/{id}/history")
  List<Map<String, Object>> history(@PathVariable long id, Authentication auth, HttpServletRequest request) {
    var actor = actors.subject(auth, request);
    var item = catalog.detail(id, actor).listing();
    // 审核意见只呈现给发布人及具备当前商品查阅权限的工作账号。
    if (actors.available(actor.userId()).isStudent() && item.sellerId() != actor.userId())
      throw new BusinessException(404, "这件商品的处理记录暂不可查看。");
    return members.history(id, actor);
  }

  @PostMapping(path = "/api/me/listing-workspace/{id}/resubmit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  // 重新送审需要同时处理保留的图片顺序、新上传文件和商品版本。
  void resubmit(@PathVariable long id, @RequestPart("listing") PublishForm form,
      @RequestPart("edit") EditPhotos edit, @RequestPart(value = "photos", required = false) List<MultipartFile> photos,
      Authentication auth, HttpServletRequest request) throws IOException {
    var actor = actors.subject(auth, request);
    var current = catalog.detail(id, actor);
    if (current.listing().sellerId() != actor.userId()) throw new BusinessException(404, "这件商品暂时找不到了。");
    if ("SOLD".equals(current.listing().status())) throw new BusinessException(409, "商品已完成交易，发布内容已锁定。");
    if (edit.version() != current.listing().rowVersion()) throw new BusinessException(409, "商品状态已更新，请刷新。");
    var kept = edit.retained() == null ? List.<Integer>of() : edit.retained();
    var upload = photos == null ? List.<MultipartFile>of() : photos;
    if (kept.size() + upload.size() > GalleryUpdate.MAX_PHOTOS
        || kept.stream().anyMatch(index -> index == null || index < 0 || index >= current.images().size()))
      throw new BusinessException(422, "请确认保留及新增的商品照片。");
    var saved = new ArrayList<String>();
    try {
      for (var photo : upload) saved.add(media.save(photo));
      var update = new GalleryUpdate(kept.stream().map(current.images()::get).toList(), saved, List.of());
      listings.resubmitGallery(actor, id, edit.version(), form.draft(), update);
    } catch (IIOException error) {
      saved.forEach(media::discardUnreferenced);
      throw new BusinessException(422, "图片文件无法读取，请重新选择JPEG或PNG照片。");
    } catch (RuntimeException | IOException error) {
      saved.forEach(media::discardUnreferenced);
      throw error;
    }
  }

  @GetMapping("/api/listings/random")
  // 抽样按账号取得可见、在售的候选，优先避开上一次刚展示的商品。
  ListingViews.Card random(Authentication authentication, HttpServletRequest request,
      @RequestParam(defaultValue = "0") long previous) {
    var actor = actors.subject(authentication, request);
    return catalog.randomAvailable(actor, previous).map(item -> ListingViews.Card.from(item, false))
        .orElseThrow(() -> new BusinessException(404, "暂时没有可浏览的好物。"));
  }

  @GetMapping("/api/listings/{id}")
  ListingViews.Detail detail(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    var item = catalog.detail(id, actor);
    return ListingViews.Detail.from(item.listing(), item.images().size(), actor.userId());
  }

  @GetMapping("/api/listings/{id}/photos/{index}")
  // 所有图集请求走和商品详情相同的可见性检查。
  ResponseEntity<Resource> photo(@PathVariable long id, @PathVariable int index,
      Authentication authentication, HttpServletRequest request) {
    // 图片用商品及顺序定位，每次读取统一走商品可见性判断。
    List<String> paths = catalog.detail(id, actors.subject(authentication, request)).images();
    if (index < 0 || index >= paths.size()) throw ListingMedia.unavailable();
    String path = paths.get(index);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(path.endsWith(".jpg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG).body(media.find(path));
  }

  @PostMapping(path = "/api/listings", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  // 文件已经保存但业务提交失败时，清理本次新增的本地文件。
  ResponseEntity<Created> publish(@RequestPart("listing") PublishForm form,
      @RequestPart("photos") List<MultipartFile> photos, Authentication authentication,
      HttpServletRequest request) throws IOException {
    var actor = actors.subject(authentication, request);
    var draft = form.draft();
    if (photos.isEmpty() || photos.size() > GalleryUpdate.MAX_PHOTOS)
      throw new BusinessException(422, "请选择1—6张商品照片。");
    var saved = new ArrayList<String>();
    try {
      for (var photo : photos) saved.add(media.save(photo));
      long id = listings.publishGallery(actor, draft, saved);
      return ResponseEntity.created(URI.create("/api/listings/" + id)).body(new Created(id, "PENDING_REVIEW"));
    } catch (IIOException error) {
      saved.forEach(media::discardUnreferenced);
      throw new BusinessException(422, "图片文件无法读取，请重新选择JPEG或PNG照片。");
    } catch (RuntimeException | IOException error) {
      saved.forEach(media::discardUnreferenced);
      throw error;
    }
  }

  record Created(long id, String status) {}
  record StateChange(String action, int version) {}
  record EditPhotos(int version, List<Integer> retained) {}
  record Managed(ListingViews.Card product, int version, boolean canEdit, boolean canResubmit, String reason, Long orderId) {}

  record PublishForm(String title, String category, String campus, String pickup, BigDecimal price,
      String condition, String description, String defects, String deliveryModes, String model) {
    ListingDraft draft() {
      return new ListingDraft(title, category, campus, pickup, price, condition, description, defects, deliveryModes, model);
    }
  }
}
