package campusloop.api;

import static org.assertj.core.api.Assertions.assertThat;

import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "campusloop.demo=true")
// 通过真实 HTTP 会话验证端到端权限与交易流程，数据库和上传目录均位于本测试的临时工作区。
class WebFlowTest {
  private static final Path DATA = createDataDirectory();
  @LocalServerPort private int port;
  @Autowired private ObjectMapper json;
  @Autowired private Database database;

  @DynamicPropertySource
  static void useIsolatedDatabase(DynamicPropertyRegistry registry) {
    registry.add("campusloop.data-root", DATA::toString);
  }

  @Test
  void anonymousSessionAndRoleBoundary() throws Exception {
    try (var client = new Browser()) {
      var denied = client.get("/api/listings");
      assertThat(denied.statusCode()).isEqualTo(401);
      var error = object(denied);
      assertThat(error.path("code").asText()).isEqualTo("LOGIN_REQUIRED");
      assertThat(error.path("traceId").asText()).isEqualTo(denied.headers().firstValue("x-request-id").orElseThrow());
      client.login("20240001", "campus");
      assertThat(client.get("/api/work/reviews").statusCode()).isEqualTo(403);
      assertThat(client.get("/api/work/roster").statusCode()).isEqualTo(403);
      assertThat(client.write("POST", "/api/auth/logout", null).statusCode()).isEqualTo(204);
      assertThat(client.get("/api/listings").statusCode()).isEqualTo(401);
    }
  }

  @Test
  void csrfAndSessionAreReissuedAfterLogin() throws Exception {
    try (var client = new Browser()) {
      var request = Map.of("username", "20240001", "portal", "campus", "password", "Demo123!");
      assertThat(client.write("POST", "/api/auth/login", request).statusCode()).isEqualTo(403);
      client.refresh();
      String anonymousId = client.cookie();
      assertThat(client.write("POST", "/api/auth/login", request).statusCode()).isEqualTo(204);
      assertThat(client.cookie()).isNotEqualTo(anonymousId);
      // 此时客户端仍持有登录前的凭据，写请求应失败。
      assertThat(client.write("POST", "/api/auth/logout", null).statusCode()).isEqualTo(403);
      assertThat(client.refresh().path("account").path("kind").asText()).isEqualTo("MEMBER");
      assertThat(client.write("POST", "/api/auth/logout", null).statusCode()).isEqualTo(204);
    }
  }

  @Test
  void detectsWrongPortalAndSeparatesStaffWorkspaces() throws Exception {
    try (var client = new Browser(); var admin = new Browser()) {
      client.refresh();
      assertThat(client.write("POST", "/api/auth/login", Map.of(
          "username", "20240001", "portal", "staff", "password", "Demo123!")).statusCode()).isEqualTo(422);
      assertThat(client.refresh().path("account").isNull()).isTrue();
      client.login("review", "staff");
      assertThat(client.refresh().path("account").path("initial").asText()).isEqualTo("审");
      assertThat(client.get("/api/listings").statusCode()).isEqualTo(403);
      assertThat(client.get("/api/work/reviews").statusCode()).isEqualTo(200);
      assertThat(client.get("/api/work/roster").statusCode()).isEqualTo(403);
      admin.login("admin", "staff");
      assertThat(object(admin.get("/api/work/roster")).size()).isPositive();
    }
  }

  @Test
  void catalogSeparatesPersonalDataAndSupportsSearchAndFavorite() throws Exception {
    try (var client = new Browser()) {
      client.login("20240001", "campus");
      var response = client.get("/api/listings?q=%E7%85%A7%E7%9B%B8%E6%9C%BA");
      assertThat(response.statusCode()).isEqualTo(200);
      var first = object(response).path("items").path(0);
      assertThat(first.path("title").asText()).contains("相机");
      assertThat(first.has("sellerId")).isFalse();
      assertThat(first.path("sellerProfile").asLong()).isPositive();
      long id = first.path("id").asLong();
      var photos = object(client.get("/api/listings/" + id)).path("photos");
      assertThat(photos.size()).isGreaterThan(1);
      assertThat(client.get(photos.get(1).asText()).statusCode()).isEqualTo(200);
      assertThat(client.get("/api/listings/" + id + "/photos/-1").statusCode()).isEqualTo(404);
      assertThat(client.get("/api/listings?page=0").statusCode()).isEqualTo(400);
      assertThat(client.get("/api/listings?budget=1.001").statusCode()).isEqualTo(400);
      var favorite = "/api/me/favorites/" + id;
      assertThat(client.write("PUT", favorite, Map.of("saved", true)).statusCode()).isEqualTo(204);
      assertThat(client.write("PUT", favorite, Map.of("saved", true)).statusCode()).isEqualTo(204);
      assertThat(object(client.get("/api/me/favorites")).path("items").findValuesAsText("title"))
          .containsOnlyOnce(first.path("title").asText());
      assertThat(client.write("PUT", favorite, Map.of("saved", false)).statusCode()).isEqualTo(204);
    }
  }

  @Test
  void publishReviewNotifyAndProtectPendingPhotos() throws Exception {
    try (var seller = new Browser(); var other = new Browser(); var reviewer = new Browser()) {
      seller.login("20240001", "campus");
      other.login("20240002", "campus");
      reviewer.login("review", "staff");
      String name = "测试审核图集";
      var created = seller.upload(name, png(), png());
      assertThat(created.statusCode()).isEqualTo(201);
      long id = object(created).path("id").asLong();
      String listing = "/api/listings/" + id;
      assertThat(object(seller.get(listing)).path("own").asBoolean()).isTrue();
      assertThat(other.get(listing).statusCode()).isEqualTo(404);
      assertThat(other.get(listing + "/photos/0").statusCode()).isEqualTo(404);
      var preview = object(reviewer.get(listing));
      assertThat(preview.path("photos").size()).isEqualTo(2);
      assertThat(reviewer.get(listing + "/photos/1").statusCode()).isEqualTo(200);
      String review = "/api/work/reviews/" + id;
      var versions = Map.of("rowVersion", preview.path("rowVersion").asInt(),
          "contentVersion", preview.path("contentVersion").asInt());
      assertThat(reviewer.write("POST", review, Map.of("decision", "reject", "reason", " ",
          "rowVersion", versions.get("rowVersion"), "contentVersion", versions.get("contentVersion"))).statusCode()).isEqualTo(422);
      var approval = Map.of("decision", "approve", "rowVersion", versions.get("rowVersion"),
          "contentVersion", versions.get("contentVersion"));
      assertThat(reviewer.write("POST", review, approval).statusCode()).isEqualTo(204);
      assertThat(reviewer.write("POST", review, approval).statusCode()).isEqualTo(409);
      assertThat(object(other.get(listing)).path("product").path("status").asText()).isEqualTo("AVAILABLE");
      assertThat(other.get(listing + "/photos/0").statusCode()).isEqualTo(200);
      var notifications = object(seller.get("/api/me/notifications"));
      assertThat(notifications.path("messages").findValuesAsText("title")).anyMatch(title -> title.contains("审核通过") && title.contains(name));
    }
  }

  @Test
  void invalidSecondPhotoLeavesNoNewUploadedFile() throws Exception {
    try (var seller = new Browser()) {
      seller.login("20240001", "campus");
      long before = uploads();
      assertThat(seller.upload("失败的图集", png(), new byte[] {1, 2, 3}).statusCode()).isEqualTo(422);
      assertThat(uploads()).isEqualTo(before);
      assertThat(object(seller.get("/api/me/listings")).path("items").findValuesAsText("title")).doesNotContain("失败的图集");
    }
  }

  @Test
  void simultaneousCheckoutRequiresPickupProofAndClosesExactlyOneOrder() throws Exception {
    // 两位买家竞争同一商品只能产生一个预订；随后验证交接码是自提履约的必要凭据。
    try (var seller = new Browser(); var first = new Browser(); var second = new Browser()) {
      seller.login("20240001", "campus");
      first.login("20240002", "campus");
      second.login("20240003", "campus");
      Published item = publish(seller, "并发验收自提");
      var one = checkout(item, "PICKUP", 0);
      var two = checkout(item, "PICKUP", 0);
      var pool = Executors.newFixedThreadPool(2);
      var start = new CountDownLatch(1);
      HttpResponse<byte[]> oneResult;
      HttpResponse<byte[]> twoResult;
      try {
        var a = pool.submit(() -> { start.await(); return first.write("POST", "/api/orders", one); });
        var b = pool.submit(() -> { start.await(); return second.write("POST", "/api/orders", two); });
        start.countDown();
        oneResult = a.get(10, TimeUnit.SECONDS);
        twoResult = b.get(10, TimeUnit.SECONDS);
      } finally { pool.shutdownNow(); }
      assertThat(new int[]{oneResult.statusCode(), twoResult.statusCode()}).containsExactlyInAnyOrder(201, 409);
      boolean firstWins = oneResult.statusCode() == 201;
      var buyer = firstWins ? first : second;
      var loser = firstWins ? second : first;
      long id = object(firstWins ? oneResult : twoResult).path("id").asLong();
      assertThat(object(buyer.write("POST", "/api/orders", firstWins ? one : two)).path("id").asLong()).isEqualTo(id);
      String path = "/api/orders/" + id;
      assertThat(loser.get(path).statusCode()).isEqualTo(404);
      assertThat(state(object(seller.write("POST", path + "/actions", action(seller, path, "accept")))))
          .isEqualTo("WAITING_HANDOVER");
      assertThat(seller.write("POST", path + "/pickup-code", Map.of()).statusCode()).isEqualTo(404);
      assertThat(buyer.write("POST", path + "/actions", action(buyer, path, "confirm")).statusCode()).isEqualTo(409);
      var missing = seller.write("POST", path + "/actions", action(seller, path, "handover"));
      assertThat(missing.statusCode()).isEqualTo(422);
      assertThat(object(missing).path("code").asText()).isEqualTo("PICKUP_REQUIRED");

      var display = object(buyer.write("POST", path + "/pickup-code", Map.of()));
      assertThat(display.path("mode").asText()).isEqualTo("DYNAMIC");
      assertThat(Duration.between(Instant.parse(display.path("serverTime").asText()),
          Instant.parse(display.path("expiresAt").asText()))).isEqualTo(Duration.ofSeconds(90));
      var priorCode = display.path("code").asText();
      assertThat(priorCode).matches("[23456789A-HJ-NP-Z]{6}").containsPattern("[2-9]").containsPattern("[A-Z]");
      database.transaction(connection -> Sql.update(connection,
          "UPDATE pickup_handoff SET issued_millis=issued_millis-90000 WHERE order_id=?", id));
      var expired = action(seller, path, "handover");
      expired.put("pickupCode", priorCode);
      assertThat(object(seller.write("POST", path + "/actions", expired)).path("code").asText()).isEqualTo("PICKUP_EXPIRED");

      var fixed = object(buyer.write("POST", path + "/pickup-code", Map.of("mode", "STATIC")));
      assertThat(fixed.path("expiresAt").isNull()).isTrue();
      assertThat(object(buyer.write("POST", path + "/pickup-code", Map.of())).path("code").asText())
          .isEqualTo(fixed.path("code").asText());
      var proof = action(seller, path, "handover");
      proof.put("pickupCode", fixed.path("code").asText().toLowerCase(java.util.Locale.ROOT));
      assertThat(state(object(seller.write("POST", path + "/actions", proof)))).isEqualTo("WAITING_CONFIRMATION");
      assertThat(state(object(seller.write("POST", path + "/actions", proof)))).isEqualTo("WAITING_CONFIRMATION");
      assertThat(seller.write("POST", path + "/actions", action(seller, path, "cancel")).statusCode()).isEqualTo(409);
      assertThat(buyer.write("POST", path + "/actions", action(buyer, path, "cancel")).statusCode()).isEqualTo(409);
      assertThat(buyer.write("POST", path + "/pickup-code", Map.of()).statusCode()).isEqualTo(409);
      assertThat(state(object(buyer.write("POST", path + "/actions", action(buyer, path, "confirm")))))
          .isEqualTo("COMPLETED");
      assertThat(object(loser.get("/api/listings/" + item.id())).path("product").path("status").asText()).isEqualTo("SOLD");
      int currentVersion = object(seller.get("/api/listings/" + item.id())).path("rowVersion").asInt();
      assertThat(seller.write("POST", "/api/me/listing-workspace/" + item.id() + "/state",
          Map.of("action", "withdraw", "version", currentVersion)).statusCode()).isEqualTo(409);
      assertThat(seller.resubmit(item.id(), currentVersion, "试图修改的已售商品", 0).statusCode()).isEqualTo(409);
      assertThat(object(buyer.get(path)).path("snapshot").path("description").asText()).isEqualTo("测试说明");
      assertThat(buyer.get(path + "/photos/0").statusCode()).isEqualTo(200);
      assertThat(loser.get(path + "/photos/0").statusCode()).isEqualTo(404);
    }
  }

  @Test
  void personalExportAndSnapshotSurviveCancellationAndListingChanges() throws Exception {
    try (var seller = new Browser(); var buyer = new Browser(); var outsider = new Browser()) {
      seller.login("20240001", "campus");
      buyer.login("20240002", "campus");
      outsider.login("20240003", "campus");
      String title = "=交易快照,样本";
      var listing = publish(seller, title);
      long id = object(buyer.write("POST", "/api/orders", checkout(listing, "PICKUP", 0))).path("id").asLong();
      String order = "/api/orders/" + id;
      assertThat(state(object(seller.write("POST", order + "/actions", action(seller, order, "accept")))))
          .isEqualTo("WAITING_HANDOVER");
      var cancel = new java.util.HashMap<>(action(buyer, order, "cancel"));
      cancel.put("cancellationReason", "UNRECOGNIZED");
      assertThat(buyer.write("POST", order + "/actions", cancel).statusCode()).isEqualTo(422);
      cancel.put("cancellationReason", "PERSONAL_CHANGE");
      var cancelled = object(buyer.write("POST", order + "/actions", cancel));
      assertThat(state(cancelled)).isEqualTo("CANCELLED");
      assertThat(cancelled.path("events").findValuesAsText("description"))
          .anyMatch(description -> description.contains("个人计划变更"));
      assertThat(state(object(buyer.write("POST", order + "/actions", cancel)))).isEqualTo("CANCELLED");
      cancel.put("cancellationReason", "MUTUAL");
      assertThat(buyer.write("POST", order + "/actions", cancel).statusCode()).isEqualTo(409);
      assertThat(reservations(List.of(listing))).isZero();
      assertThat(object(seller.get("/api/me/notifications?kind=trade")).path("messages").findValuesAsText("title"))
          .contains("交易已取消");
      String product = "/api/listings/" + listing.id();
      var current = object(seller.get(product));
      assertThat(current.path("product").path("status").asText()).isEqualTo("AVAILABLE");
      var oldPhoto = buyer.get(order + "/photos/0");
      var manage = "/api/me/listing-workspace/" + listing.id();
      assertThat(seller.write("POST", manage + "/state", Map.of("action", "withdraw", "version",
          current.path("rowVersion").asInt())).statusCode()).isEqualTo(204);
      int version = object(seller.get(product)).path("rowVersion").asInt();
      assertThat(seller.resubmit(listing.id(), version, "新发布内容", 0).statusCode()).isEqualTo(204);
      var saved = object(buyer.get(order));
      assertThat(saved.path("order").path("title").asText()).isEqualTo(title);
      assertThat(saved.path("snapshot").path("description").asText()).isEqualTo("测试说明");
      assertThat(buyer.get(order + "/photos/0").body()).isEqualTo(oldPhoto.body());

      String endpoint = "/api/orders/export";
      var command = new java.util.HashMap<String, Object>(Map.of("side", "personal", "status", "CANCELLED",
          "q", "交易快照", "selection", "buying", "included", List.of(), "excluded", List.of()));
      var csv = buyer.write("POST", endpoint, command);
      assertThat(csv.statusCode()).isEqualTo(200);
      assertThat(csv.headers().firstValue("Content-Type").orElse("")).startsWith("text/csv");
      assertThat(new String(csv.body(), StandardCharsets.UTF_8)).startsWith("\ufeff")
          .contains("\"\t=交易快照,样本\"", "\"买入\"", "\"交易已取消\"");
      command.put("selection", "selling");
      assertThat(new String(seller.write("POST", endpoint, command).body(), StandardCharsets.UTF_8)).contains("\"卖出\"");
      command.put("selection", "all");
      command.put("excluded", List.of(id));
      assertThat(buyer.write("POST", endpoint, command).statusCode()).isEqualTo(422);
      command.put("selection", "none");
      command.put("excluded", List.of());
      command.put("included", List.of(id));
      assertThat(buyer.write("POST", endpoint, command).statusCode()).isEqualTo(200);
      assertThat(outsider.write("POST", endpoint, command).statusCode()).isEqualTo(422);
    }
  }

  @Test
  void memberListsSupportThreePageSizesAndBoundedNavigation() throws Exception {
    try (var owner = new Browser(); var buyer = new Browser()) {
      owner.login("20240001", "campus");
      buyer.login("20240002", "campus");
      database.transaction(c -> {
        // 同一个商品集合覆盖四种列表，并保留真实的排序、权限与关联条件。
        Sql.update(c, """
            INSERT INTO listing(title,category,campus,pickup_point,price,original_price,condition_grade,defects,
              description,image_path,seller_id,status,published_at)
            SELECT CONCAT('分页回归商品', x),'other',campus,pickup_point,price,original_price,condition_grade,'',
              '分页回归',image_path,1,'AVAILABLE',TIMESTAMP '2024-01-01 00:00:00'
            FROM listing CROSS JOIN SYSTEM_RANGE(1,105) WHERE id=1
            """);
        Sql.update(c, """
            INSERT INTO favorite(user_id,listing_id,created_at)
            SELECT 2,id,published_at FROM listing WHERE title LIKE '分页回归商品%'
            """);
        Sql.update(c, """
            INSERT INTO trade_order(listing_id,buyer_id,seller_id,status,snapshot_title,snapshot_price,snapshot_condition,
              snapshot_defects,snapshot_image,snapshot_campus,snapshot_pickup,content_version,created_at,updated_at)
            SELECT id,2,seller_id,'CANCELLED',title,price,condition_grade,'',image_path,campus,pickup_point,
              content_version,published_at,published_at FROM listing WHERE title LIKE '分页回归商品%'
            """);
        return null;
      });
      try {
        assertPagination(buyer, "/api/listings?q=分页回归商品&");
        assertPagination(buyer, "/api/me/favorites?q=分页回归商品&");
        assertPagination(buyer, "/api/orders?side=buying&");
        assertPagination(owner, "/api/me/listing-workspace?status=AVAILABLE&");
        assertPagination(buyer, "/api/listings?sort=preferred&q=分页回归商品&");
        var order = object(buyer.get("/api/orders?pageSize=100")).path("items").get(0);
        assertThat(buyer.get(order.path("cover").asText()).statusCode()).isEqualTo(200);
      } finally {
        database.transaction(c -> {
          Sql.update(c, "DELETE FROM trade_order WHERE snapshot_title LIKE '分页回归商品%'");
          Sql.update(c, "DELETE FROM favorite WHERE listing_id IN (SELECT id FROM listing WHERE title LIKE '分页回归商品%')");
          Sql.update(c, "DELETE FROM listing WHERE title LIKE '分页回归商品%'");
          return null;
        });
      }
    }
  }

  private void assertPagination(Browser actor, String endpoint) throws Exception {
    endpoint = endpoint.replace("分页回归商品", java.net.URLEncoder.encode("分页回归商品", StandardCharsets.UTF_8));
    var initial = object(actor.get(endpoint + "page=1"));
    int total = initial.path("total").asInt();
    assertThat(total).isGreaterThan(100);
    assertThat(initial.path("items").size()).isEqualTo(20);
    assertThat(initial.path("pages").asInt()).isEqualTo((total + 19) / 20);
    var first = object(actor.get(endpoint + "pageSize=50&page=1"));
    var second = object(actor.get(endpoint + "pageSize=50&page=2"));
    var large = object(actor.get(endpoint + "pageSize=100"));
    assertThat(first.path("items").size()).isEqualTo(50);
    assertThat(second.path("items").size()).isEqualTo(50);
    var combined = new ArrayList<>(first.path("items").findValuesAsText("id"));
    combined.addAll(second.path("items").findValuesAsText("id"));
    assertThat(large.path("items").findValuesAsText("id")).containsExactlyElementsOf(combined).doesNotHaveDuplicates();
    var last = object(actor.get(endpoint + "pageSize=100&page=99"));
    assertThat(last.path("page").asInt()).isEqualTo(last.path("pages").asInt());
    assertThat(last.path("items").size()).isEqualTo(total - 100);
    assertThat(actor.get(endpoint + "pageSize=21").statusCode()).isEqualTo(400);
  }

  @Test
  void courierUsesAddressAndTrackingWithoutPickupCode() throws Exception {
    try (var buyer = new Browser(); var seller = new Browser()) {
      seller.login("20240002", "campus");
      buyer.login("20240001", "campus");
      var item = publish(seller, "快递验收商品", "COURIER");
      long receiver = address(buyer, "买家");
      long sender = address(seller, "卖家");
      assertThat(object(buyer.get("/api/me/addresses?forTrade=receiver")).findValuesAsText("recipient")).contains("买家");
      var result = buyer.write("POST", "/api/orders", checkout(item, "COURIER", receiver));
      assertThat(result.statusCode()).isEqualTo(201);
      String path = "/api/orders/" + object(result).path("id").asLong();
      assertThat(state(object(seller.write("POST", path + "/actions", action(seller, path, "accept")))))
          .isEqualTo("WAITING_HANDOVER");
      assertThat(object(buyer.get(path + "/meeting")).path("canPropose").asBoolean()).isFalse();
      assertThat(buyer.write("POST", path + "/pickup-code", Map.of()).statusCode()).isEqualTo(409);
      var ship = action(seller, path, "handover");
      ship.put("shipping", Map.of("senderAddressId", sender, "carrier", "课堂快递", "tracking", "TEST123456"));
      var delivered = object(seller.write("POST", path + "/actions", ship));
      assertThat(state(delivered)).isEqualTo("WAITING_CONFIRMATION");
      assertThat(delivered.path("fulfillment").path("tracking").asText()).isEqualTo("TEST123456");
      assertThat(buyer.write("POST", path + "/actions", action(buyer, path, "cancel")).statusCode()).isEqualTo(409);
      assertThat(state(object(buyer.write("POST", path + "/actions", action(buyer, path, "confirm")))))
          .isEqualTo("COMPLETED");
    }
  }

  @Test
  void displaysAcceptanceDeadlineAndPublishesAutomaticExpiry() throws Exception {
    try (var buyer = new Browser(); var seller = new Browser()) {
      buyer.login("20240002", "campus");
      seller.login("20240003", "campus");
      var listing = publish(seller, "接单倒计时验证");
      long id = object(buyer.write("POST", "/api/orders", checkout(listing, "PICKUP", 0))).path("id").asLong();
      String path = "/api/orders/" + id;
      var initial = object(buyer.get(path));
      var remaining = Duration.between(Instant.parse(initial.path("serverTime").asText()),
          Instant.parse(initial.path("acceptDeadline").asText()));
      assertThat(remaining.toSeconds()).isBetween(1_780L, 1_800L);
      assertThat(initial.path("events").findValuesAsText("action")).containsExactly("create");
      try (var stream = buyer.events()) {
        assertThat(stream.readLine()).isEqualTo(":ready");
        database.transaction(c -> Sql.update(c,
            "UPDATE trade_order SET accept_deadline=DATEADD('SECOND',-1,CURRENT_TIMESTAMP) WHERE id=?", id));
        awaitSignal(stream, "order");
        var closed = object(buyer.get(path));
        assertThat(state(closed)).isEqualTo("EXPIRED");
        assertThat(closed.path("acceptDeadline").isNull()).isTrue();
        assertThat(closed.path("events").findValuesAsText("action")).containsExactly("expire", "create");
        assertThat(closed.path("events").get(0).path("actor").asText()).isEqualTo("系统");
        assertThat(reservations(List.of(listing))).isZero();
      }
    }
  }

  @Test
  void pickupMeetingCanBeCounterProposedAndNeedsTheOtherParticipantsApproval() throws Exception {
    try (var buyer = new Browser(); var seller = new Browser(); var other = new Browser()) {
      buyer.login("20240002", "campus");
      seller.login("20240003", "campus");
      other.login("20240001", "campus");
      var listing = publish(seller, "自提预约验证");
      long id = object(buyer.write("POST", "/api/orders", checkout(listing, "PICKUP", 0))).path("id").asLong();
      String order = "/api/orders/" + id, meeting = order + "/meeting";
      var future = Instant.now().plusSeconds(7200).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
      var propose = Map.of("action", "propose", "version", 0, "startsAt", future.toString(), "place", "一食堂门口");
      assertThat(other.get(meeting).statusCode()).isEqualTo(404);
      assertThat(other.write("POST", meeting, propose).statusCode()).isEqualTo(404);
      assertThat(buyer.write("POST", meeting, propose).statusCode()).isEqualTo(409);
      var accepted = object(seller.write("POST", order + "/actions", action(seller, order, "accept")));
      assertThat(state(accepted)).isEqualTo("WAITING_HANDOVER");
      assertThat(buyer.write("POST", meeting, Map.of("action", "propose", "version", 0, "place", "一食堂门口",
          "startsAt", future.minusSeconds(10800).toString())).statusCode()).isEqualTo(422);
      var sent = object(buyer.write("POST", meeting, propose));
      assertThat(sent.path("meeting").path("version").asInt()).isEqualTo(1);
      assertThat(sent.path("canConfirm").asBoolean()).isFalse();
      var stale = Map.of("action", "confirm", "version", 1);
      assertThat(buyer.write("POST", meeting, stale).statusCode()).isEqualTo(409);
      assertThat(object(seller.get(meeting)).path("canConfirm").asBoolean()).isTrue();
      var later = future.plusSeconds(1800);
      var counter = object(seller.write("POST", meeting, Map.of("action", "propose", "version", 1,
          "startsAt", later.toString(), "place", "图书馆南门")));
      assertThat(counter.path("meeting").path("version").asInt()).isEqualTo(2);
      assertThat(buyer.write("POST", meeting, stale).statusCode()).isEqualTo(409);
      var confirmed = object(buyer.write("POST", meeting, Map.of("action", "confirm", "version", 2)));
      assertThat(confirmed.path("meeting").path("confirmed").asBoolean()).isTrue();
      assertThat(confirmed.path("meeting").path("startsAt").asText()).isEqualTo(later.toString());
      assertThat(confirmed.path("meeting").path("place").asText()).isEqualTo("图书馆南门");
      var detail = object(seller.get(order));
      assertThat(state(detail)).isEqualTo("WAITING_HANDOVER");
      assertThat(detail.path("version").asInt()).isEqualTo(accepted.path("version").asInt());
      assertThat(detail.path("events").findValuesAsText("action"))
          .containsExactly("meeting:confirm", "meeting:propose", "meeting:propose", "accept", "create");
      assertThat(object(seller.get("/api/me/notifications?kind=trade")).path("messages").findValuesAsText("title"))
          .contains("自提预约已确认");
      assertThat(seller.write("POST", order + "/actions", action(seller, order, "cancel")).statusCode()).isEqualTo(200);
      assertThat(object(buyer.get(meeting)).path("canPropose").asBoolean()).isFalse();
      assertThat(object(buyer.get(meeting)).path("meeting").path("confirmed").asBoolean()).isTrue();
    }
  }

  @Test
  void concurrentCancellationAndShipmentCommitOnlyOneOutcome() throws Exception {
    // 取消和发货共享订单状态竞争；每轮同时核验订单、商品、预订、运单、事件与通知结果。
    var evidence = new ArrayList<String>();
    evidence.add("round,cancel_http,ship_http,order,listing,reservations,tracking_saved,action_event,notifications");
    try (var buyer = new Browser(); var seller = new Browser()) {
      buyer.login("20240002", "campus");
      seller.login("20240003", "campus");
      long receiver = address(buyer, "并发收件人"), sender = address(seller, "并发寄件人");
      var pool = Executors.newFixedThreadPool(2);
      try {
        for (int round = 1; round <= 8; round++) {
          var listing = publish(seller, "取消与发货竞争" + round, "COURIER");
          long id = object(buyer.write("POST", "/api/orders", checkout(listing, "COURIER", receiver))).path("id").asLong();
          String path = "/api/orders/" + id;
          assertThat(seller.write("POST", path + "/actions", action(seller, path, "accept")).statusCode()).isEqualTo(200);
          var cancel = action(buyer, path, "cancel");
          var ship = action(seller, path, "handover");
          ship.put("shipping", Map.of("senderAddressId", sender, "carrier", "课堂快递", "tracking", "RACE12345"));
          var ready = new CountDownLatch(2);
          var start = new CountDownLatch(1);
          var first = pool.submit(() -> { ready.countDown(); start.await(); return buyer.write("POST", path + "/actions", cancel); });
          var second = pool.submit(() -> { ready.countDown(); start.await(); return seller.write("POST", path + "/actions", ship); });
          assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
          start.countDown();
          int cancelled = first.get(10, TimeUnit.SECONDS).statusCode(), shipped = second.get(10, TimeUnit.SECONDS).statusCode();
          assertThat(new int[]{cancelled, shipped}).containsExactlyInAnyOrder(200, 409);

          boolean cancelWins = cancelled == 200;
          var detail = object(buyer.get(path));
          String product = object(seller.get("/api/listings/" + listing.id())).path("product").path("status").asText();
          String tracking = detail.path("fulfillment").path("tracking").asText();
          long reservations = reservations(List.of(listing));
          String action = cancelWins ? "cancel" : "handover";
          assertThat(state(detail)).isEqualTo(cancelWins ? "CANCELLED" : "WAITING_CONFIRMATION");
          assertThat(product).isEqualTo(cancelWins ? "AVAILABLE" : "RESERVED");
          assertThat(reservations).isEqualTo(cancelWins ? 0 : 1);
          assertThat(tracking).isEqualTo(cancelWins ? "" : "RACE12345");
          assertThat(detail.path("events").findValuesAsText("action")).containsExactly(action, "accept", "create");
          long notifications = database.read(c -> {
            try (var query = Sql.prepare(c, """
                SELECT COUNT(*) FROM user_message m JOIN notification_event n ON n.id=m.event_id
                JOIN order_event e ON e.id=n.source_event_id
                WHERE n.source_kind='ORDER' AND n.source_id=? AND e.action IN ('cancel','handover')
                """, id); var rows = query.executeQuery()) { rows.next(); return rows.getLong(1); }
          });
          assertThat(notifications).isEqualTo(1);
          evidence.add(String.join(",", Integer.toString(round), Integer.toString(cancelled), Integer.toString(shipped),
              state(detail), product, Long.toString(reservations), Boolean.toString(!tracking.isEmpty()), action,
              Long.toString(notifications)));
        }
      } finally {
        pool.shutdownNow();
      }
    }
    Files.write(Path.of("target", "order-action-race.csv"), evidence, StandardCharsets.UTF_8);
  }

  @Test
  void presenceCountsAccountsAndSharesStatusBetweenProfileAndMessages() throws Exception {
    try (var admin = new Browser(); var buyer = new Browser(); var seller = new Browser(); var secondSeller = new Browser()) {
      assertThat(buyer.get("/api/market/presence").statusCode()).isEqualTo(401);
      admin.login("admin", "staff");
      heartbeat(admin, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 1, true);
      assertThat(object(admin.get("/api/work/presence")).fieldNames()).toIterable().containsExactly("total");
      long baseline = object(admin.get("/api/work/presence")).path("total").asLong();
      buyer.login("20240002", "campus");
      seller.login("20240001", "campus");
      secondSeller.login("20240001", "campus");
      heartbeat(buyer, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", 1, true);
      heartbeat(seller, "cccccccccccccccccccccccccccccccc", 1, true);
      heartbeat(secondSeller, "dddddddddddddddddddddddddddddddd", 1, true);
      assertThat(object(admin.get("/api/work/presence")).path("total").asLong()).isEqualTo(baseline + 2);
      var marketPresence = object(buyer.get("/api/market/presence"));
      assertThat(marketPresence.fieldNames()).toIterable().containsExactly("total");
      assertThat(marketPresence.path("total").asLong()).isEqualTo(baseline + 2);
      var item = publish(seller, "会话与在线状态验收");
      long peerId = seller.refresh().path("account").path("id").asLong();
      String profile = "/api/members/" + peerId;
      var message = buyer.write("POST", "/api/conversations", Map.of("source", "listing", "sourceId", item.id(),
          "body", "请问今天方便自提吗？", "key", UUID.randomUUID().toString()));
      assertThat(message.statusCode()).isEqualTo(200);
      String thread = "/api/conversations/" + object(message).path("thread").asLong();
      assertThat(object(buyer.get(profile)).path("presence").path("online").asBoolean()).isTrue();
      assertThat(object(buyer.get(thread)).path("presence").path("online").asBoolean()).isTrue();
      assertThat(admin.get(profile).statusCode()).isEqualTo(403);
      assertThat(buyer.get("/api/work/presence").statusCode()).isEqualTo(403);
      assertThat(seller.write("POST", "/api/auth/logout", null).statusCode()).isEqualTo(204);
      assertThat(object(buyer.get(profile)).path("presence").path("online").asBoolean()).isTrue();
      heartbeat(secondSeller, "dddddddddddddddddddddddddddddddd", 2, false);
      assertThat(object(buyer.get(profile + "/presence")).path("online").asBoolean()).isFalse();
      assertThat(secondSeller.write("POST", "/api/auth/logout", null).statusCode()).isEqualTo(204);
      assertThat(object(buyer.get(profile)).path("presence").path("minutesAgo").asInt()).isZero();
      assertThat(object(buyer.get(thread)).path("presence").path("online").asBoolean()).isFalse();
      assertThat(object(admin.get("/api/work/presence")).path("total").asLong()).isEqualTo(baseline + 1);
      assertThat(object(buyer.get("/api/market/presence")).path("total").asLong()).isEqualTo(baseline + 1);
    }
  }

  @Test
  void demoShowsOwnedListingsAndBothSidesOfTheSeededConversation() throws Exception {
    try (var su = new Browser(); var lin = new Browser()) {
      su.login("20240001", "campus");
      lin.login("20240002", "campus");
      assertThat(object(su.get("/api/me/listings")).findValuesAsText("title"))
          .contains("浅色机械键盘 · 84键", "暖光阅读台灯 · 待审核", "智能手表 · 含充电线");
      assertThat(object(lin.get("/api/listings")).findValuesAsText("title")).doesNotContain("暖光阅读台灯 · 待审核");
      assertThat(object(su.get("/api/conversations/91")).path("peerName").asText()).isEqualTo("林然");
      assertThat(object(lin.get("/api/conversations/91")).path("peerName").asText()).isEqualTo("苏晴");
      assertThat(object(su.get("/api/me/notifications?kind=listing")).findValuesAsText("title"))
          .contains("键盘已通过审核");
      assertThat(object(lin.get("/api/me/notifications?kind=trade")).findValuesAsText("title"))
          .contains("耳机订单等待交接");
    }
  }

  @Test
  void personalPublishingRestoresPhotosAndRespectsOwnershipAndVersion() throws Exception {
    try (var owner = new Browser(); var other = new Browser(); var reviewer = new Browser()) {
      owner.login("20240001", "campus");
      other.login("20240002", "campus");
      reviewer.login("review", "staff");
      long id = object(owner.upload("可撤回的键盘", png(), png())).path("id").asLong();
      String listing = "/api/listings/" + id;
      String workspace = "/api/me/listing-workspace/" + id;
      int initial = object(owner.get(listing)).path("rowVersion").asInt();
      var withdraw = Map.of("action", "withdraw", "version", initial);
      assertThat(other.write("POST", workspace + "/state", withdraw).statusCode()).isEqualTo(404);
      assertThat(owner.write("POST", workspace + "/state", withdraw).statusCode()).isEqualTo(204);
      var offline = object(owner.get(listing));
      int version = offline.path("rowVersion").asInt();
      assertThat(offline.path("product").path("status").asText()).isEqualTo("WITHDRAWN");
      assertThat(object(owner.get("/api/me/listing-workspace?status=WITHDRAWN")).path("counts").path("WITHDRAWN").asInt()).isPositive();

      assertThat(owner.resubmit(id, initial, "已修改的键盘", 0).statusCode()).isEqualTo(409);
      assertThat(owner.resubmit(id, version, "已修改的键盘", 5).statusCode()).isEqualTo(422);
      assertThat(owner.resubmit(id, version, "已修改的键盘", 1).statusCode()).isEqualTo(204);
      var pending = object(reviewer.get(listing));
      assertThat(pending.path("photos")).hasSize(1);
      assertThat(pending.path("contentVersion").asInt()).isGreaterThan(offline.path("contentVersion").asInt());
      assertThat(other.get(listing + "/history").statusCode()).isEqualTo(404);
      assertThat(object(reviewer.get(listing + "/history")).size()).isGreaterThanOrEqualTo(3);
      assertThat(owner.write("POST", workspace + "/state", Map.of("action", "withdraw", "version",
          pending.path("rowVersion").asInt())).statusCode()).isEqualTo(204);
      int finalVersion = object(owner.get(listing)).path("rowVersion").asInt();
      assertThat(owner.write("POST", workspace + "/state", Map.of("action", "delete", "version",
          finalVersion)).statusCode()).isEqualTo(204);
      assertThat(object(owner.get("/api/me/listing-workspace")).findValuesAsText("title")).doesNotContain("已修改的键盘");
    }
  }

  @Test
  void rankingAndHiddenItemsShareCatalogVisibility() throws Exception {
    try (var viewer = new Browser()) {
      viewer.login("20240001", "campus");
      var recommended = object(viewer.get("/api/listings?sort=preferred&strategy=BUDGET_FIRST&budget=300"));
      assertThat(recommended.path("items").findValuesAsText("title")).doesNotContain("浅色机械键盘 · 84键");
      assertThat(recommended.path("scores").size()).isPositive();
      var first = recommended.path("items").get(0);
      String scoreKey = first.path("id").asText();
      assertThat(recommended.path("scores").path(scoreKey).path("components").has("价格")).isTrue();
      var path = "/api/me/hidden/" + scoreKey;
      assertThat(viewer.write("PUT", path, Map.of("hidden", true)).statusCode()).isEqualTo(204);
      assertThat(object(viewer.get("/api/me/hidden")).findValuesAsText("title")).contains(first.path("title").asText());
      assertThat(object(viewer.get("/api/listings?sort=preferred&budget=300")).path("scores").has(scoreKey)).isFalse();
      assertThat(viewer.write("PUT", path, Map.of("hidden", false)).statusCode()).isEqualTo(204);
      assertThat(object(viewer.get("/api/me/hidden")).findValuesAsText("title")).doesNotContain(first.path("title").asText());
    }
  }

  @Test
  void accountActivationVersionedProfileAndAddressesStayPersonal() throws Exception {
    try (var admin = new Browser(); var student = new Browser(); var other = new Browser()) {
      admin.login("admin", "staff");
      String number = "20241331";
      var roster = admin.write("POST", "/api/work/admin/students", Map.of(
          "number", number, "name", "资料验收账号", "campus", "虎溪校区"));
      assertThat(roster.statusCode()).isEqualTo(201);
      String credential = object(roster).path("credential").asText();
      student.refresh();
      var activation = Map.of("number", number, "credential", credential, "name", "测试同学", "password", "Strong123!");
      assertThat(student.write("POST", "/api/auth/activate", activation).statusCode()).isEqualTo(204);
      assertThat(student.refresh().path("account").path("name").asText()).isEqualTo("测试同学");
      int profileVersion = object(student.get("/api/me/profile")).path("version").asInt();
      var update = Map.of("version", profileVersion, "name", "新昵称", "campus", "沙坪坝校区", "color", "blue", "bio", "爱读书");
      assertThat(student.write("PUT", "/api/me/profile", update).statusCode()).isEqualTo(204);
      assertThat(student.write("PUT", "/api/me/profile", update).statusCode()).isEqualTo(409);
      assertThat(student.refresh().path("account").path("name").asText()).isEqualTo("新昵称");
      long first = address(student, "地址一"), second = address(student, "地址二");
      var entries = object(student.get("/api/me/addresses"));
      int version = 0;
      for (var entry : entries) if (entry.path("id").asLong() == second) version = entry.path("version").asInt();
      assertThat(version).isPositive();
      var address = Map.of("version", version, "recipient", "地址二", "phone", "13800000000",
          "region", "重庆市沙坪坝区", "detail", "新地址", "preferred", true);
      other.login("20240002", "campus");
      assertThat(other.write("PUT", "/api/me/addresses/" + second, address).statusCode()).isEqualTo(404);
      assertThat(student.write("PUT", "/api/me/addresses/" + second, address).statusCode()).isEqualTo(204);
      var defaults = object(student.get("/api/me/addresses"));
      assertThat(defaults.findValues("preferred").stream().filter(JsonNode::asBoolean).count()).isEqualTo(1);
      assertThat(defaults).anyMatch(entry -> entry.path("id").asLong() == second && entry.path("preferred").asBoolean());
      assertThat(student.write("DELETE", "/api/me/addresses/" + second + "?version=" + version, null).statusCode()).isEqualTo(409);
      assertThat(student.write("DELETE", "/api/me/addresses/" + second + "?version=" + (version + 1), null).statusCode()).isEqualTo(204);
      assertThat(object(student.get("/api/me/addresses")).path(0).path("id").asLong()).isEqualTo(first);
    }
  }

  @Test
  void conversationDeletesOnlyOwnReadSnapshotAndOrdersExposeRatings() throws Exception {
    try (var seller = new Browser(); var buyer = new Browser(); var other = new Browser()) {
      seller.login("20240001", "campus");
      buyer.login("20240002", "campus");
      other.login("20240003", "campus");
      var item = publish(seller, "会话快照验收");
      long thread = object(buyer.write("POST", "/api/conversations", Map.of("source", "listing",
          "sourceId", item.id(), "body", "先问商品情况", "key", UUID.randomUUID().toString()))).path("thread").asLong();
      String path = "/api/conversations/" + thread;
      assertThat(buyer.get(path + "/cover").statusCode()).isEqualTo(200);
      assertThat(other.get(path + "/cover").statusCode()).isEqualTo(404);
      assertThat(seller.write("POST", path + "/messages", Map.of("body", "后来到达的回复",
          "key", UUID.randomUUID().toString())).statusCode()).isEqualTo(200);
      var selection = Map.of("selection", Map.of(Long.toString(thread), 1));
      assertThat(other.write("POST", "/api/conversations/delete", selection).statusCode()).isEqualTo(404);
      assertThat(buyer.write("POST", "/api/conversations/delete", selection).statusCode()).isEqualTo(204);
      assertThat(object(buyer.get(path)).findValuesAsText("body")).contains("后来到达的回复").doesNotContain("先问商品情况");
      assertThat(object(seller.get(path)).findValuesAsText("body")).contains("先问商品情况", "后来到达的回复");

      var completed = object(seller.get("/api/orders?status=COMPLETED&q=%E9%94%AE%E7%9B%98"));
      assertThat(completed.path("items")).anyMatch(order -> order.path("id").asLong() == 2);
      assertThat(buyer.get("/api/orders/2/feedback").statusCode()).isEqualTo(404);
      var sellerReview = Map.of("rating", 5, "content", "交接清楚", "conditionMatched", true);
      assertThat(seller.write("POST", "/api/orders/2/feedback", sellerReview).statusCode()).isEqualTo(201);
      assertThat(seller.write("POST", "/api/orders/2/feedback", sellerReview).statusCode()).isEqualTo(201);
      assertThat(seller.write("POST", "/api/orders/2/feedback", Map.of("rating", 5, "content", "交接清楚",
          "conditionMatched", false)).statusCode()).isEqualTo(409);
      assertThat(seller.write("POST", "/api/orders/2/feedback", Map.of("rating", 3, "content", "重复评价")).statusCode()).isEqualTo(409);
      assertThat(object(other.get("/api/members/3/feedback")).findValuesAsText("content")).contains("交接清楚");
      String reverse = "/api/orders/2/buyer-feedback";
      assertThat(seller.write("POST", reverse, Map.of("rating", 5)).statusCode()).isEqualTo(403);
      assertThat(buyer.write("POST", reverse, Map.of("rating", 5)).statusCode()).isEqualTo(404);
      assertThat(other.write("POST", reverse, Map.of("rating", 6)).statusCode()).isEqualTo(422);
      assertThat(other.write("POST", reverse, Map.of("rating", 5)).statusCode()).isEqualTo(204);
      assertThat(other.write("POST", reverse, Map.of("rating", 5)).statusCode()).isEqualTo(204);
      assertThat(other.write("POST", reverse, Map.of("rating", 4)).statusCode()).isEqualTo(409);
      assertThat(seller.get(reverse).statusCode()).isEqualTo(403);
      assertThat(object(other.get(reverse)).path("rating").asInt()).isEqualTo(5);
      var sellerCredit = object(other.get("/api/members/3")).path("credit").path("seller");
      assertThat(sellerCredit.path("conditionReports").asLong()).isGreaterThanOrEqualTo(1);
      assertThat(sellerCredit.path("conditionMatches").asLong()).isGreaterThanOrEqualTo(1);
    }
  }

  @Test
  void administratorUsesPreviewAuditRuntimeAndAuthorizedCsvDownload() throws Exception {
    try (var admin = new Browser(); var reviewer = new Browser(); var student = new Browser()) {
      admin.login("admin", "staff");
      reviewer.login("review", "staff");
      student.login("20240001", "campus");
      String work = "/api/work/admin";
      assertThat(reviewer.get(work + "/audit").statusCode()).isEqualTo(403);
      assertThat(student.get(work + "/operations").statusCode()).isEqualTo(403);
      var state = object(admin.get(work + "/governance"));
      long revision = state.path("revision").asLong();
      var preview = admin.write("POST", work + "/governance/preview", Map.of("action", "account",
          "revision", revision, "user", 4, "operation", "freeze", "reason", "隔离验收"));
      assertThat(preview.statusCode()).isEqualTo(200);
      String token = object(preview).path("token").asText();
      assertThat(object(admin.get(work + "/governance?user=4")).path("selectedUser").path("frozen").asBoolean()).isFalse();
      assertThat(admin.write("POST", work + "/governance/commit", Map.of("token", token)).statusCode()).isEqualTo(200);
      assertThat(object(admin.get(work + "/governance?user=4")).path("selectedUser").path("frozen").asBoolean()).isTrue();
      assertThat(object(admin.get(work + "/audit?result=SUCCESS")).path("total").asInt()).isPositive();
      var check = object(admin.write("POST", work + "/operations", Map.of("action", "check")));
      assertThat(object(admin.get(work + "/operations?run=" + check.path("run").asLong())).path("check").path("total").asInt()).isPositive();
      var started = admin.write("POST", work + "/exports", Map.of("kind", "TRADES", "key", UUID.randomUUID().toString()));
      assertThat(started.statusCode()).isEqualTo(202);
      long id = object(started).path("id").asLong();
      JsonNode job = null;
      for (int attempt = 0; attempt < 35; attempt++) {
        job = object(admin.get(work + "/exports?id=" + id)).path("selected");
        if (job.path("terminal").asBoolean()) break;
        Thread.sleep(150);
      }
      assertThat(job.path("status").asText()).isEqualTo("SUCCEEDED");
      assertThat(reviewer.get(work + "/exports/" + id + "/download").statusCode()).isEqualTo(403);
      assertThat(admin.get(work + "/exports/" + id + "/download").statusCode()).isEqualTo(200);
    }
  }

  private void heartbeat(Browser browser, String tab, long sequence, boolean active) throws Exception {
    assertThat(browser.write("POST", "/api/session/activity", Map.of("tab", tab, "sequence", sequence,
        "active", active)).statusCode()).isEqualTo(204);
  }

  @Test
  void streamSignalsCommittedMessagesAndAttachmentsHaveTheSameRecallRules() throws Exception {
    // SSE 只负责提示刷新；读取权限、附件访问和撤回结果仍由会话接口及消息游标确认。
    try (var buyer = new Browser(); var seller = new Browser(); var other = new Browser()) {
      assertThat(buyer.get("/api/me/events").statusCode()).isEqualTo(401);
      buyer.login("20240002", "campus");
      seller.login("20240001", "campus");
      other.login("20240003", "campus");
      var item = publish(seller, "聊天附件和实时通知");
      assertThat(seller.write("POST", "/api/me/notifications/read-all", null).statusCode()).isEqualTo(204);
      int contactPages = object(seller.get("/api/conversations")).path("pages").asInt();
      for (int page = 1; page <= contactPages; page++) {
        for (var contact : object(seller.get("/api/conversations?page=" + page)).path("items")) {
          seller.write("POST", "/api/conversations/" + contact.path("id").asLong() + "/read",
              Map.of("through", contact.path("lastSequence").asLong()));
        }
      }
      assertThat(object(seller.get("/api/me/unread")).path("unread").asBoolean()).isFalse();
      try (var stream = seller.events()) {
        assertThat(stream.readLine()).isEqualTo(":ready");
        var initial = buyer.attach("/api/conversations/attachments", png(),
            Map.of("key", UUID.randomUUID().toString(), "source", "listing", "sourceId", String.valueOf(item.id())));
        assertThat(initial.statusCode()).isEqualTo(200);
        awaitSignal(stream, "conversation");
        assertThat(object(seller.get("/api/me/unread")).path("unread").asBoolean()).isTrue();
        long id = object(initial).path("thread").asLong();
        String thread = "/api/conversations/" + id;
        String asset = thread + "/attachments/1";
        var picked = object(seller.get(thread + "?after=0")).path("messages").get(0);
        assertThat(picked.path("attachment").asText()).isEqualTo(asset);
        var file = seller.get(asset);
        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(file.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(other.get(asset).statusCode()).isEqualTo(404);
        assertThat(other.get(thread + "?after=0").statusCode()).isEqualTo(404);

        String recall = thread + "/messages/1/retract";
        assertThat(seller.write("POST", recall, null).statusCode()).isEqualTo(404);
        assertThat(buyer.write("POST", recall, null).statusCode()).isEqualTo(204);
        awaitSignal(stream, "conversation");
        assertThat(object(seller.get("/api/me/unread")).path("unread").asBoolean()).isFalse();
        assertThat(object(seller.get("/api/conversations?unread=true")).path("items").isEmpty()).isTrue();
        assertThat(buyer.write("POST", recall, null).statusCode()).isEqualTo(204);
        assertThat(seller.get(asset).statusCode()).isEqualTo(404);
        assertThat(object(seller.get(thread + "?after=1")).path("retracted").get(0).asLong()).isEqualTo(1);
        assertThat(buyer.get(thread + "/messages/1/draft").statusCode()).isEqualTo(404);

        var message = buyer.write("POST", thread + "/messages",
            Map.of("key", UUID.randomUUID().toString(), "body", "一条需要检验撤回时限的消息 👍"));
        assertThat(message.statusCode()).isEqualTo(200);
        database.transaction(c -> Sql.update(c, """
            UPDATE inquiry_message SET created_at=DATEADD('SECOND',-121,CURRENT_TIMESTAMP)
            WHERE thread_id=? AND sequence_no=2
            """, id));
        assertThat(buyer.write("POST", thread + "/messages/2/retract", null).statusCode()).isEqualTo(409);
        assertThat(object(seller.get(thread + "?after=1")).path("messages").get(0).path("retracted").asBoolean()).isFalse();
        assertThat(buyer.attach(thread + "/attachments", new byte[]{4, 9, 12}, Map.of("key", UUID.randomUUID().toString()))
            .statusCode()).isEqualTo(422);

        String text = "约在图书馆门口见 😊";
        assertThat(buyer.write("POST", thread + "/messages", Map.of("key", UUID.randomUUID().toString(),
            "body", text)).statusCode()).isEqualTo(200);
        assertThat(buyer.write("POST", thread + "/messages/3/retract", null).statusCode()).isEqualTo(204);
        String draft = thread + "/messages/3/draft";
        assertThat(object(buyer.get(thread + "?after=3")).path("editableRetractions").path("3").asLong())
            .isBetween(1L, 60_000L);
        assertThat(object(buyer.get(draft)).path("body").asText()).isEqualTo(text);
        assertThat(buyer.get(draft).headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(seller.get(draft).statusCode()).isEqualTo(404);
        assertThat(other.get(draft).statusCode()).isEqualTo(404);
        var publicMessage = object(seller.get(thread + "?after=2")).path("messages").get(0);
        assertThat(publicMessage.path("body").asText()).isEmpty();
        assertThat(publicMessage.has("editMillis")).isFalse();

        // 分别置于时限前与时限线上，验证草稿按撤回时间而非消息发送时间失效。
        database.transaction(c -> Sql.update(c, """
            UPDATE inquiry_retraction SET retracted_at=DATEADD('SECOND',-59,CURRENT_TIMESTAMP)
            WHERE thread_id=? AND sequence_no=3
            """, id));
        assertThat(buyer.get(draft).statusCode()).isEqualTo(200);
        database.transaction(c -> Sql.update(c, """
            UPDATE inquiry_retraction SET retracted_at=DATEADD('SECOND',-60,CURRENT_TIMESTAMP)
            WHERE thread_id=? AND sequence_no=3
            """, id));
        assertThat(buyer.get(draft).statusCode()).isEqualTo(404);
        assertThat(object(buyer.get(thread + "?after=2")).path("messages").get(0).has("editMillis")).isFalse();
      }
    }
  }

  private static void awaitSignal(BufferedReader reader, String type) throws Exception {
    var executor = Executors.newSingleThreadExecutor();
    try {
      var signal = executor.submit(() -> {
        String line;
        while ((line = reader.readLine()) != null)
          if (line.equals("data:" + type)) return true;
        return false;
      });
      assertThat(signal.get(5, TimeUnit.SECONDS)).isTrue();
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void comparesHotListingWithIndependentListings() throws Exception {
    // 同商品请求应在商品锁上串行化，不同商品则应能并行受理；每轮结束都检查并释放预订。
    int clients = 8;
    var buyers = new ArrayList<Browser>();
    try (var seller = new Browser()) {
      // 压测账号和商品独立于演示账号，避免改变演示列表第一页。
      for (int i = 0; i <= clients; i++) {
        String account = String.valueOf(2990000000000L + i);
        database.governance(c -> {
          long user = Sql.insert(c, """
              INSERT INTO app_user(username,display_name,password_hash,avatar_color,campus,initial_role)
              SELECT ?,?,password_hash,avatar_color,campus,'MEMBER' FROM app_user WHERE username='20240002'
          """, account, "并发测试账号");
          Sql.update(c, "INSERT INTO auth_user_role VALUES(?,'MEMBER')", user);
          return null;
        });
        var browser = i == clients ? seller : new Browser();
        if (i < clients) buyers.add(browser);
        browser.login(account, "campus");
      }
      var hot = publish(seller, "多人竞购同一件商品");
      var different = new ArrayList<Published>();
      for (int i = 0; i < clients; i++) different.add(publish(seller, "不同商品并发 " + (i + 1)));
      var out = new ArrayList<String>();
      out.add("scene,round,requests,success,conflicts,effective_reservations,batch_ms,p50_ms,p95_ms,throughput_rps");
      for (int round = 1; round <= 3; round++) {
        var a = race(buyers, java.util.Collections.nCopies(clients, hot));
        assertThat(a).filteredOn(result -> result.status() == 201).hasSize(1);
        assertThat(a).filteredOn(result -> result.status() == 409).hasSize(clients - 1);
        assertThat(reservations(List.of(hot))).isEqualTo(1);
        out.add(stats("same_listing", round, a, 1));
        release(a, buyers);
        assertThat(reservations(List.of(hot))).isZero();

        var b = race(buyers, different);
        assertThat(b).allMatch(result -> result.status() == 201);
        assertThat(reservations(different)).isEqualTo(clients);
        out.add(stats("different_listings", round, b, clients));
        release(b, buyers);
        assertThat(reservations(different)).isZero();
      }
      Files.write(Path.of("target", "concurrency-results.csv"), out, StandardCharsets.UTF_8);
    } finally {
      for (Browser buyer : buyers) buyer.close();
    }
  }

  private record Attempt(int buyer, int status, long order, long started, long finished) {}

  private List<Attempt> race(List<Browser> buyers, List<Published> listings) throws Exception {
    var executor = Executors.newFixedThreadPool(buyers.size());
    var ready = new CountDownLatch(buyers.size());
    var start = new CountDownLatch(1);
    var tasks = new ArrayList<java.util.concurrent.Future<Attempt>>();
    try {
      for (int i = 0; i < buyers.size(); i++) {
        int index = i;
        var command = checkout(listings.get(i), "PICKUP", 0);
        tasks.add(executor.submit(() -> {
          ready.countDown();
          start.await();
          long began = System.nanoTime();
          var response = buyers.get(index).write("POST", "/api/orders", command);
          return new Attempt(index, response.statusCode(), object(response).path("id").asLong(), began, System.nanoTime());
        }));
      }
      // 让所有客户端先就绪再同时放行，避免线程启动先后掩盖并发竞争。
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      var result = new ArrayList<Attempt>();
      for (var task : tasks) result.add(task.get(15, TimeUnit.SECONDS));
      return result;
    } finally {
      executor.shutdownNow();
    }
  }

  private long reservations(List<Published> listings) {
    var targets = listings.stream().map(Published::id).collect(java.util.stream.Collectors.toSet());
    return database.read(c -> {
      long total = 0;
      try (var statement = Sql.prepare(c, "SELECT listing_id FROM active_reservation");
          var rows = statement.executeQuery()) {
        while (rows.next()) if (targets.contains(rows.getLong(1))) total++;
      }
      return total;
    });
  }

  private void release(List<Attempt> results, List<Browser> buyers) throws Exception {
    for (var result : results) if (result.status() == 201) {
      var buyer = buyers.get(result.buyer());
      String path = "/api/orders/" + result.order();
      assertThat(buyer.write("POST", path + "/actions", action(buyer, path, "cancel")).statusCode()).isEqualTo(200);
    }
  }

  private static String stats(String scene, int round, List<Attempt> results, int active) {
    var latency = results.stream().mapToLong(item -> item.finished() - item.started()).sorted().toArray();
    double totalMs = (results.stream().mapToLong(Attempt::finished).max().orElseThrow()
        - results.stream().mapToLong(Attempt::started).min().orElseThrow()) / 1_000_000.0;
    return String.format(java.util.Locale.ROOT, "%s,%d,%d,%d,%d,%d,%.2f,%.2f,%.2f,%.2f", scene, round, results.size(),
        results.stream().filter(r -> r.status() == 201).count(), results.stream().filter(r -> r.status() == 409).count(),
        active, totalMs, latency[(int) Math.ceil(latency.length * .5) - 1] / 1_000_000.0,
        latency[(int) Math.ceil(latency.length * .95) - 1] / 1_000_000.0, results.size() * 1000 / totalMs);
  }

  private record Published(long id, int version) {}

  private Published publish(Browser seller, String name) throws Exception { return publish(seller, name, "PICKUP"); }

  private Published publish(Browser seller, String name, String delivery) throws Exception {
    try (var reviewer = new Browser()) {
      reviewer.login("review", "staff");
      var created = seller.uploadWithMethod(name, delivery, png());
      assertThat(created.statusCode()).isEqualTo(201);
      long id = object(created).path("id").asLong();
      var detail = object(reviewer.get("/api/listings/" + id));
      int version = detail.path("contentVersion").asInt();
      var decision = reviewer.write("POST", "/api/work/reviews/" + id, Map.of("rowVersion", detail.path("rowVersion").asInt(),
          "contentVersion", version, "decision", "approve"));
      assertThat(decision.statusCode()).isEqualTo(204);
      return new Published(id, version);
    }
  }

  private Map<String, Object> action(Browser actor, String path, String verb) throws Exception {
    var values = new java.util.HashMap<String, Object>();
    values.put("action", verb);
    values.put("version", object(actor.get(path)).path("version").asInt());
    values.put("key", UUID.randomUUID().toString());
    return values;
  }

  private static Map<String, Object> checkout(Published item, String method, long address) {
    return Map.of("listingId", item.id(), "contentVersion", item.version(), "key", UUID.randomUUID().toString(),
        "method", method, "addressId", address);
  }

  private long address(Browser actor, String recipient) throws Exception {
    var response = actor.write("POST", "/api/me/addresses", Map.of("recipient", recipient, "phone", "13800000000",
        "region", "重庆市沙坪坝区", "detail", "测试地址"));
    assertThat(response.statusCode()).isEqualTo(201);
    return object(response).path("id").asLong();
  }

  private static String state(JsonNode response) { return response.path("order").path("status").asText(); }

  private JsonNode object(HttpResponse<byte[]> response) throws IOException { return json.readTree(response.body()); }

  private static long uploads() throws IOException {
    try (var files = Files.list(DATA.resolve("demo/uploads"))) { return files.count(); }
  }

  private static byte[] png() throws IOException {
    var bytes = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", bytes);
    return bytes.toByteArray();
  }

  private static Path createDataDirectory() {
    try { return Files.createTempDirectory(Files.createDirectories(Path.of("target")), "http-test-").toAbsolutePath(); }
    catch (IOException error) { throw new IllegalStateException(error); }
  }

  private final class Browser implements AutoCloseable {
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
    private String header = "X-CSRF-TOKEN";
    private String token = "";

    JsonNode refresh() throws Exception {
      var data = object(get("/api/session"));
      header = data.path("csrfHeader").asText();
      token = data.path("csrfToken").asText();
      assertThat(token).isNotEmpty();
      return data;
    }

    String cookie() {
      return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("CAMPUSLOOP4SESSION"))
          .findFirst().orElseThrow().getValue();
    }

    void login(String username, String portal) throws Exception {
      refresh();
      assertThat(write("POST", "/api/auth/login", Map.of("username", username, "portal", portal, "password", "Demo123!")).statusCode()).isEqualTo(204);
      refresh();
    }

    HttpResponse<byte[]> get(String path) throws Exception { return send(base(path).GET()); }

    BufferedReader events() throws Exception {
      var response = http.send(base("/api/me/events").header("Accept", "text/event-stream").GET().build(),
          HttpResponse.BodyHandlers.ofInputStream());
      assertThat(response.statusCode()).isEqualTo(200);
      return new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
    }

    HttpResponse<byte[]> attach(String path, byte[] content, Map<String, String> fields) throws Exception {
      String boundary = "chat-" + UUID.randomUUID();
      var body = new ByteArrayOutputStream();
      for (var field : fields.entrySet())
        append(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
            + "\"\r\n\r\n" + field.getValue() + "\r\n");
      append(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"photo\"; filename=\"attach.png\""
          + "\r\nContent-Type: application/octet-stream\r\n\r\n");
      body.write(content);
      append(body, "\r\n--" + boundary + "--\r\n");
      return send(base(path).header(header, token).header("Content-Type", "multipart/form-data; boundary=" + boundary)
          .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())));
    }

    HttpResponse<byte[]> write(String method, String path, Object value) throws Exception {
      var request = base(path);
      if (!token.isEmpty()) request.header(header, token);
      if (value == null) return send(request.method(method, HttpRequest.BodyPublishers.noBody()));
      return send(request.header("Content-Type", "application/json")
          .method(method, HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(value))));
    }

    HttpResponse<byte[]> upload(String title, byte[]... photos) throws Exception {
      return uploadWithMethod(title, "PICKUP", photos);
    }

    HttpResponse<byte[]> uploadWithMethod(String title, String method, byte[]... photos) throws Exception {
      String marker = "CampusLoop" + UUID.randomUUID();
      var data = new ByteArrayOutputStream();
      append(data, "--" + marker + "\r\nContent-Disposition: form-data; name=\"listing\"\r\nContent-Type: application/json\r\n\r\n");
      data.write(json.writeValueAsBytes(Map.of("title", title, "category", "other", "campus", "虎溪校区",
          "price", "25.00", "condition", "近新", "description", "测试说明", "pickup", "第一食堂", "deliveryModes", method)));
      for (byte[] photo : photos) {
        append(data, "\r\n--" + marker + "\r\nContent-Disposition: form-data; name=\"photos\"; filename=\"sample.png\"\r\nContent-Type: image/png\r\n\r\n");
        data.write(photo);
      }
      append(data, "\r\n--" + marker + "--\r\n");
      return send(base("/api/listings").header(header, token).header("Content-Type", "multipart/form-data; boundary=" + marker)
          .POST(HttpRequest.BodyPublishers.ofByteArray(data.toByteArray())));
    }

    HttpResponse<byte[]> resubmit(long listing, int version, String title, int photo) throws Exception {
      String marker = "CampusLoopEdit" + UUID.randomUUID();
      var data = new ByteArrayOutputStream();
      append(data, "--" + marker + "\r\nContent-Disposition: form-data; name=\"listing\"\r\nContent-Type: application/json\r\n\r\n");
      data.write(json.writeValueAsBytes(Map.of("title", title, "category", "digital", "campus", "虎溪校区",
          "price", "28.00", "condition", "良好", "description", "保留第二张照片", "pickup", "图书馆南门", "deliveryModes", "PICKUP")));
      append(data, "\r\n--" + marker + "\r\nContent-Disposition: form-data; name=\"edit\"\r\nContent-Type: application/json\r\n\r\n");
      data.write(json.writeValueAsBytes(Map.of("version", version, "retained", java.util.List.of(photo))));
      append(data, "\r\n--" + marker + "--\r\n");
      return send(base("/api/me/listing-workspace/" + listing + "/resubmit").header(header, token)
          .header("Content-Type", "multipart/form-data; boundary=" + marker)
          .POST(HttpRequest.BodyPublishers.ofByteArray(data.toByteArray())));
    }

    private HttpRequest.Builder base(String path) {
      return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(8));
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws Exception {
      return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Override public void close() {
      if (!token.isEmpty()) {
        try { write("POST", "/api/auth/logout", null); }
        catch (Exception failure) { throw new IllegalStateException("无法关闭测试会话", failure); }
      }
      cookies.getCookieStore().removeAll();
    }
  }

  private static void append(ByteArrayOutputStream bytes, String value) throws IOException {
    bytes.write(value.getBytes(StandardCharsets.UTF_8));
  }
}
