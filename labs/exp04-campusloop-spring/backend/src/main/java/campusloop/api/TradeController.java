package campusloop.api;

import campusloop.application.AddressBook;
import campusloop.application.BusinessException;
import campusloop.application.DeliverySelection;
import campusloop.application.FeedbackService;
import campusloop.application.OrderService;
import campusloop.application.PageRequest;
import campusloop.application.PickupCodes;
import campusloop.application.ShippingInput;
import campusloop.authorization.AccessSubject;
import campusloop.domain.Listing;
import campusloop.domain.OrderRecord;
import campusloop.domain.OrderStatus;
import campusloop.domain.PostalAddress;
import campusloop.jobs.CsvReportWriter;
import campusloop.jobs.FormulaSafeReportWriter;
import campusloop.jobs.JobService;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.FulfillmentStore;
import campusloop.persistence.GalleryStore;
import campusloop.persistence.FeedbackRepository;
import campusloop.persistence.OrderRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TradeController {
  private final Database database;
  private final OrderService orders;
  private final OrderRepository records;
  private final CurrentActor actors;
  private final PickupCodes codes;
  private final AddressBook addresses;
  private final FeedbackService feedback;
  private final FeedbackRepository evaluations;
  private final MemberFeed feed;
  private final ListingMedia media;
  private final Clock clock;

  TradeController(Database database, OrderService orders, OrderRepository records,
      CurrentActor actors, PickupCodes codes, AddressBook addresses, FeedbackService feedback, FeedbackRepository evaluations,
      MemberFeed feed, ListingMedia media, Clock clock) {
    this.database = database;
    this.orders = orders;
    this.records = records;
    this.actors = actors;
    this.codes = codes;
    this.addresses = addresses;
    this.feedback = feedback;
    this.evaluations = evaluations;
    this.feed = feed;
    this.media = media;
    this.clock = clock;
  }

  // 下单请求带商品内容版本和提交键，先将交付方式与地址组合成同一份选择。
  @PostMapping("/api/orders")
  ResponseEntity<Created> create(@RequestBody Create command, Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    if (command.method() == null) throw new BusinessException(422, "请选择交易方式。");
    long id = orders.create(actor, command.listingId(), command.contentVersion(), command.key(),
        new DeliverySelection(command.method(), command.addressId()));
    feed.changed("order", id);
    return ResponseEntity.created(URI.create("/api/orders/" + id)).body(new Created(id));
  }

  @GetMapping("/api/orders")
  OrderPage list(@RequestParam(defaultValue = "personal") String side, @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "all") String status, @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "20") int pageSize,
      Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    var result = records.page(actor, side, status, q, new PageRequest(page, pageSize), false);
    List<OrderSummary> items = ((List<?>) result.get("items")).stream().map(OrderRecord.class::cast)
        .map(order -> summarize(order, actor)).toList();
    return new OrderPage(items, ((Number) result.get("page")).intValue(), ((Number) result.get("pages")).intValue(),
        ((Number) result.get("total")).longValue(), ((Number) result.get("buyingTotal")).longValue(),
        ((Number) result.get("sellingTotal")).longValue());
  }

  @PostMapping("/api/orders/export")
  // 导出输入同时保留当前筛选条件与逐笔勾选差异，服务端按参与关系计算最终范围。
  ResponseEntity<byte[]> export(@Valid @RequestBody PersonalExport input, Authentication authentication,
      HttpServletRequest request) throws IOException {
    var actor = actors.subject(authentication, request);
    var items = records.personalExport(actor, input.side(), input.status(), input.q(), input.selection(),
        input.included(), input.excluded(), JobService.MAX_ROWS);
    if (items.isEmpty()) throw new BusinessException(422, "当前勾选范围内没有可导出的交易。");
    var output = new ByteArrayOutputStream();
    try (var writer = new FormulaSafeReportWriter(new CsvReportWriter(output))) {
      writer.header(List.of("订单编号", "商品名称", "买卖方向", "订单金额（元）", "交易阶段", "交易方式", "商品校区", "下单时间", "最近更新"));
      for (var order : items) {
        writer.row(List.of(order.getNumber(), order.title(), order.buyerId() == actor.userId() ? "买入" : "卖出",
            order.price().toPlainString(), order.getStatusLabel(), order.getDeliveryLabel(), order.campus(),
            order.getCreatedLabel(), order.getUpdatedLabel()));
      }
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
        .header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename("campusloop-trades.csv").build().toString())
        .body(output.toByteArray());
  }

  @GetMapping("/api/orders/{id}")
  OrderDetail order(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
    return detail(id, actors.subject(authentication, request));
  }

  @GetMapping("/api/orders/{id}/photos/{index}")
  // 快照图片通过订单参与关系授权，按下单时记录的图片位置读取。
  ResponseEntity<Resource> snapshotPhoto(@PathVariable long id, @PathVariable int index,
      Authentication authentication, HttpServletRequest request) {
    List<String> photos = records.photos(id, actors.subject(authentication, request));
    if (index < 0 || index >= photos.size()) throw ListingMedia.unavailable();
    String path = photos.get(index);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(path.endsWith(".jpg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG).body(media.find(path));
  }

  @PostMapping("/api/orders/{id}/actions")
  // 订单动作统一交给业务状态机，返回执行后的最新订单视图。
  OrderDetail act(@PathVariable long id, @RequestBody Action command, Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    if (command.action() == null) throw new BusinessException(400, "请选择订单操作。");
    ShippingInput shipping = command.shipping() == null ? null : command.shipping().input();
    orders.act(actor, id, command.action(), command.version(), command.key(), shipping, command.pickupCode(),
        command.cancellationReason());
    feed.changed("order", id);
    return detail(id, actor);
  }

  @PostMapping("/api/orders/{id}/pickup-code")
  // 交接码包含短时凭据，响应显式禁用缓存，避免浏览器复用旧码。
  ResponseEntity<PickupCodes.Display> code(@PathVariable long id, @RequestBody CodeMode command,
      Authentication authentication, HttpServletRequest request) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(codes.display(actors.subject(authentication, request), id, command.mode(), command.replace()));
  }

  @GetMapping("/api/me/addresses")
  List<AddressView> addresses(@RequestParam(defaultValue = "") String forTrade,
      Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    var items = switch (forTrade) {
      case "receiver" -> addresses.forTrade(actor, false);
      case "sender" -> addresses.forTrade(actor, true);
      case "" -> addresses.list(actor);
      default -> throw new BusinessException(400, "地址用途无效。");
    };
    return items.stream().map(AddressView::from).toList();
  }

  @PostMapping("/api/me/addresses")
  @ResponseStatus(HttpStatus.CREATED)
  Created saveAddress(@RequestBody AddressInput input, Authentication authentication, HttpServletRequest request) {
    var actor = actors.subject(authentication, request);
    return new Created(addresses.save(actor, new PostalAddress(0, actor.userId(), input.recipient(),
        input.phone(), input.region(), input.detail(), input.preferred(), 0)));
  }

  @PutMapping("/api/me/addresses/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void updateAddress(@PathVariable long id, @RequestBody AddressInput input, Authentication auth, HttpServletRequest request) {
    var actor = actors.subject(auth, request);
    addresses.save(actor, new PostalAddress(id, actor.userId(), input.recipient(),
        input.phone(), input.region(), input.detail(), input.preferred(), input.version()));
  }

  @DeleteMapping("/api/me/addresses/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void deleteAddress(@PathVariable long id, @RequestParam int version, Authentication auth, HttpServletRequest request) {
    addresses.remove(actors.subject(auth, request), id, version);
  }

  @GetMapping("/api/orders/{id}/feedback")
  Map<String, Object> feedback(@PathVariable long id, Authentication auth, HttpServletRequest request) {
    return evaluations.forOrder(id, actors.subject(auth, request));
  }

  @PostMapping("/api/orders/{id}/feedback")
  @ResponseStatus(HttpStatus.CREATED)
  Created rate(@PathVariable long id, @RequestBody Feedback input, Authentication auth, HttpServletRequest request) {
    return new Created(feedback.submit(actors.subject(auth, request), id, input.rating(), input.content(), input.conditionMatched()));
  }

  @GetMapping("/api/orders/{id}/buyer-feedback")
  Map<String, Integer> buyerRating(@PathVariable long id, Authentication auth, HttpServletRequest request) {
    return evaluations.buyerRating(id, actors.subject(auth, request));
  }

  @PostMapping("/api/orders/{id}/buyer-feedback")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void rateBuyer(@PathVariable long id, @RequestBody BuyerRating input, Authentication auth, HttpServletRequest request) {
    feedback.rateBuyer(actors.subject(auth, request), id, input.rating());
  }

  // 把订单事件、双方可用动作和履约信息组合成详情响应，供一次页面刷新使用。
  private OrderDetail detail(long id, AccessSubject actor) {
    // 收寄快照和对方资料只在参与人校验成功后读取。
    return database.snapshot(connection -> {
      var order = OrderRepository.authorized(connection, id, actor);
      OrderRepository.requireParticipant(order, actor.userId());
      boolean buyer = order.buyerId() == actor.userId();
      var peer = CatalogRepository.user(connection, buyer ? order.sellerId() : order.buyerId());
      var actions = List.of("accept", "handover", "confirm", "cancel").stream()
          .filter(action -> order.status().next(action, buyer, !buyer) != null).toList();
      var fulfillment = order.isCourier() ? FulfillmentStore.details(connection, id) : Map.<String, Object>of();
      var images = GalleryStore.order(connection, id, order.image());
      var photos = IntStream.range(0, images.size()).mapToObj(index -> photoUrl(id, index)).toList();
      var snapshot = new ProductSnapshot(Listing.categoryLabel(order.category()), order.description(), order.condition(),
          order.defects(), order.model(), photos);
      Instant deadline = order.status() == OrderStatus.REQUESTED
          ? order.deadline().atZone(clock.getZone()).toInstant() : null;
      return new OrderDetail(summarize(order, actor), order.rowVersion(), order.listingId(), order.campus(),
          order.pickup(), peer.id(), peer.name(), peer.getInitial(), actions, fulfillment, snapshot,
          deadline, clock.instant(), OrderRepository.events(connection, id));
    });
  }

  private static OrderSummary summarize(OrderRecord order, AccessSubject actor) {
    return new OrderSummary(order.id(), order.getNumber(), order.title(), order.getPrice(),
        order.status().name(), order.getStatusLabel(), order.getDeliveryMethod(), order.getDeliveryLabel(),
        order.buyerId() == actor.userId(), order.getCreatedLabel(), order.getUpdatedLabel(), photoUrl(order.id(), 0));
  }

  private static String photoUrl(long id, int index) { return "/api/orders/" + id + "/photos/" + index; }

  record Create(long listingId, int contentVersion, String method, long addressId, String key) {}
  record PersonalExport(@NotBlank String side, @NotBlank String status, @NotNull String q, @NotBlank String selection,
      @NotNull @Size(max = 1000) List<@NotNull @Positive Long> included,
      @NotNull @Size(max = 1000) List<@NotNull @Positive Long> excluded) {}
  record Created(long id) {}
  record Action(String action, int version, String key, String pickupCode, Shipping shipping, String cancellationReason) {}
  record Shipping(long senderAddressId, String carrier, String tracking) {
    ShippingInput input() { return new ShippingInput(senderAddressId, carrier, tracking); }
  }
  record CodeMode(PickupCodes.Mode mode, boolean replace) {}
  record Feedback(int rating, String content, Boolean conditionMatched) {}
  record BuyerRating(int rating) {}
  record AddressInput(String recipient, String phone, String region, String detail, boolean preferred, int version) {}
  record AddressView(long id, String recipient, String phone, String region, String detail, boolean preferred, int version) {
    static AddressView from(PostalAddress address) {
      return new AddressView(address.id(), address.recipient(), address.phone(), address.region(), address.detail(), address.preferred(), address.version());
    }
  }
  record OrderSummary(long id, String number, String title, String price, String status, String statusLabel,
      String delivery, String deliveryLabel, boolean buyer, String created, String updated, String cover) {}
  record OrderPage(List<OrderSummary> items, int page, int pages, long total, long buyingTotal, long sellingTotal) {}
  record ProductSnapshot(String category, String description, String condition, String defects, String model, List<String> photos) {}
  record OrderDetail(OrderSummary order, int version, long listingId, String campus, String pickup,
      long peerId, String peer, String peerInitial, List<String> actions, Map<String, Object> fulfillment,
      ProductSnapshot snapshot, Instant acceptDeadline, Instant serverTime, List<Map<String, Object>> events) {}
}
