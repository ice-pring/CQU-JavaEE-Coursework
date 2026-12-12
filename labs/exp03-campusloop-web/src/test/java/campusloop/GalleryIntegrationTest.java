package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.*;
import campusloop.authorization.*;
import campusloop.persistence.*;
import campusloop.reliability.ConsistencyChecks;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

// 图集顺序、交易证据、权限和故障回滚都在隔离真实数据库中验证。
final class GalleryIntegrationTest {
  @TempDir static Path directory;
  private static Path baseline;
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC);
  private static final List<String> SIX =
      List.of(
          "assets/images/camera.jpg",
          "assets/images/books.jpg",
          "assets/images/keyboard.jpg",
          "assets/images/lamp.jpg",
          "assets/images/backpack.jpg",
          "assets/images/watch.jpg");
  private Database db;
  private ListingService listings;
  private CatalogRepository catalog;
  private OrderService trading;
  private OrderRepository orders;
  private final AccessSubject seller = AccessSubject.assigned(2), buyer = AccessSubject.assigned(1);

  @BeforeAll
  static void seed() throws Exception {
    baseline = directory.resolve("baseline");
    try (var db = new Database(baseline)) {
      SeedData.initialize(db, CLOCK, true);
      ScopedPolicyFixture.install(db);
    }
  }

  @BeforeEach
  void setup() throws Exception {
    Path path = directory.resolve(UUID.randomUUID().toString());
    Files.copy(Path.of(baseline + ".mv.db"), Path.of(path + ".mv.db"));
    db = new Database(path);
    listings = new ListingService(db, CLOCK);
    catalog = new CatalogRepository(db);
    trading = new OrderService(db, CLOCK);
    orders = new OrderRepository(db);
  }

  @AfterEach
  void close() {
    db.close();
  }

  private ListingDraft draft() {
    return new ListingDraft(
        "图集与快照验证", "digital", "虎溪校区", "图书馆南门", new BigDecimal("66.00"), "良好", "多角度照片对应本次商品内容。", "");
  }

  private long publish(List<String> images) {
    return listings.publishGallery(seller, draft(), images);
  }

  private long scalar(String sql, Object... args) {
    return db.read(
        c -> {
          try (var s = Sql.prepare(c, sql, args);
              var r = s.executeQuery()) {
            r.next();
            return r.getLong(1);
          }
        });
  }

  private void update(String sql, Object... args) {
    db.transaction(
        c -> {
          Sql.update(c, sql, args);
          return null;
        });
  }

  private void fails(int status, org.junit.jupiter.api.function.Executable action) {
    assertEquals(status, assertThrows(BusinessException.class, action).getStatus());
  }

  private void approve(long id) {
    var row = catalog.get(id);
    listings.review(5, id, row.rowVersion(), row.contentVersion(), "approve", "");
  }

  private List<String> photos(long id) {
    return catalog.detail(id, seller).images();
  }

  private long withdrawn() {
    long id = publish(SIX);
    listings.withdraw(seller, id, 1);
    return id;
  }

  @Test
  void seedBackfillsEveryCurrentAndHistoricalCoverOnce() throws Exception {
    assertEquals(
        scalar("SELECT COUNT(*) FROM listing"),
        scalar("SELECT COUNT(*) FROM listing_photo WHERE position=0"));
    assertEquals(
        scalar("SELECT COUNT(*) FROM trade_order"), scalar("SELECT COUNT(*) FROM order_photo"));
    assertEquals(3, catalog.detail(1, buyer).images().size());
    assertEquals(catalog.get(1).image(), catalog.detail(1, buyer).images().get(0));
    update("DELETE FROM listing_photo WHERE listing_id=1");
    SeedData.initialize(db, CLOCK, true);
    assertEquals(0, scalar("SELECT COUNT(*) FROM listing_photo WHERE listing_id=1"));
    assertEquals(
        "ERROR",
        db.snapshot(c -> new ConsistencyChecks().inspect(c, LocalDateTime.now(CLOCK))).stream()
            .filter(f -> "listing-gallery".equals(f.code()))
            .findFirst()
            .orElseThrow()
            .severity());
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 6})
  void acceptedBoundaryKeepsExactOrderAndCover(int count) {
    var images = SIX.subList(0, count);
    long id = publish(images);
    assertEquals(images, photos(id));
    assertEquals(images.get(0), catalog.get(id).image());
    assertEquals(count, scalar("SELECT COUNT(*) FROM listing_photo WHERE listing_id=?", id));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 7})
  void rejectedBoundaryLeavesNoBusinessOrAudit(int count) {
    List<String> images = count == 0 ? List.of() : new ArrayList<>(SIX);
    if (count == 7) images.add("assets/images/coffee.jpg");
    long before = scalar("SELECT COUNT(*) FROM listing"),
        audit = scalar("SELECT COUNT(*) FROM auth_audit");
    fails(422, () -> publish(images));
    assertEquals(before, scalar("SELECT COUNT(*) FROM listing"));
    assertEquals(audit, scalar("SELECT COUNT(*) FROM auth_audit"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "../private.png",
        "https://example.com/a.png",
        "media/not-a-token.png",
        "assets/images/../../private.jpg",
        "<script>.png"
      })
  void arbitraryImagePathsAreRejected(String path) {
    fails(422, () -> publish(List.of(path)));
  }

  @Test
  void duplicateReferenceRejected() {
    fails(422, () -> publish(List.of(SIX.get(0), SIX.get(0))));
  }

  @Test
  void reorderRetainAppendAndChangeCoverAreOneContentRevision() {
    long id = withdrawn();
    var keep = List.of(SIX.get(0), SIX.get(2));
    var added = List.of("assets/images/coffee.jpg");
    listings.resubmitGallery(
        seller,
        id,
        2,
        draft(),
        new GalleryUpdate(keep, added, List.of("new:0", "old:" + SIX.get(2), "old:" + SIX.get(0))));
    assertEquals(List.of(added.get(0), SIX.get(2), SIX.get(0)), photos(id));
    var listing = catalog.get(id);
    assertEquals(2, listing.contentVersion());
    assertEquals(3, listing.rowVersion());
    assertEquals("PENDING_REVIEW", listing.status());
    assertEquals(added.get(0), listing.image());
  }

  @Test
  void previousSingleImageApiPreservesGalleryWhenNoReplacement() {
    long id = withdrawn();
    listings.resubmit(seller, id, 2, draft(), null);
    assertEquals(SIX, photos(id));
  }

  @Test
  void previousReplacementApiReplacesGalleryWithNewSingleCover() {
    long id = withdrawn();
    listings.resubmit(seller, id, 2, draft(), "assets/images/coffee.jpg");
    assertEquals(List.of("assets/images/coffee.jpg"), photos(id));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "old:assets/images/coffee.jpg",
        "new:9",
        "old:assets/images/camera.jpg|old:assets/images/camera.jpg",
        "new:0"
      })
  void forgedMissingOrDuplicateSortTokensLeaveCurrentContent(String tokens) {
    long id = withdrawn();
    long events = scalar("SELECT COUNT(*) FROM listing_event WHERE listing_id=?", id);
    fails(
        422,
        () ->
            listings.resubmitGallery(
                seller,
                id,
                2,
                draft(),
                new GalleryUpdate(SIX, List.of(), Arrays.asList(tokens.split("\\|")))));
    assertEquals(SIX, photos(id));
    assertEquals(1, catalog.get(id).contentVersion());
    assertEquals("WITHDRAWN", catalog.get(id).status());
    assertEquals(events, scalar("SELECT COUNT(*) FROM listing_event WHERE listing_id=?", id));
  }

  @Test
  void foreignRetainedPhotoAndEmptySelectionRejected() {
    long id = withdrawn();
    fails(
        422,
        () ->
            listings.resubmitGallery(
                seller,
                id,
                2,
                draft(),
                new GalleryUpdate(List.of("assets/images/coffee.jpg"), List.of(), List.of())));
    fails(
        422,
        () ->
            listings.resubmitGallery(
                seller, id, 2, draft(), new GalleryUpdate(List.of(), List.of(), List.of())));
    assertEquals(SIX, photos(id));
  }

  @Test
  void staleVersionAndWrongOwnerCannotRewriteGallery() {
    long id = withdrawn();
    var update = new GalleryUpdate(SIX, List.of(), List.of());
    fails(409, () -> listings.resubmitGallery(seller, id, 1, draft(), update));
    fails(404, () -> listings.resubmitGallery(buyer, id, 2, draft(), update));
    assertEquals(SIX, photos(id));
  }

  @Test
  void pendingPhotosFollowObjectPermissionAndBecomePublicAfterReview() {
    long id = publish(SIX);
    fails(404, () -> catalog.detail(id, buyer));
    assertEquals(SIX, catalog.detail(id, AccessSubject.assigned(5)).images());
    approve(id);
    assertEquals(SIX, catalog.detail(id, null).images());
  }

  @Test
  void orderKeepsAllOriginalPhotosAfterCancellationAndSellerReplacesCurrentGallery() {
    long id = publish(SIX);
    approve(id);
    long order = trading.create(buyer, id, 1, UUID.randomUUID().toString());
    assertEquals(SIX, orders.photos(order, buyer));
    assertEquals(SIX, orders.photos(order, seller));
    fails(404, () -> orders.photos(order, AccessSubject.assigned(3)));
    assertEquals(SIX, orders.photos(order, AccessSubject.assigned(8)));
    trading.act(buyer, order, "cancel", 1, UUID.randomUUID().toString());
    var current = catalog.get(id);
    listings.withdraw(seller, id, current.rowVersion());
    current = catalog.get(id);
    listings.resubmitGallery(
        seller,
        id,
        current.rowVersion(),
        draft(),
        new GalleryUpdate(List.of(), List.of("assets/images/coffee.jpg"), List.of()));
    assertEquals(List.of("assets/images/coffee.jpg"), photos(id));
    assertEquals(SIX, orders.photos(order, buyer));
    assertEquals(SIX.get(0), orders.get(order, buyer).image());
  }

  @Test
  void orderFailureRollsBackGalleryRowsWithReservationAndBusiness() {
    long id = publish(SIX);
    approve(id);
    long ordersBefore = scalar("SELECT COUNT(*) FROM trade_order"),
        photosBefore = scalar("SELECT COUNT(*) FROM order_photo");
    update(
        "ALTER TABLE active_reservation ADD CONSTRAINT reject_gallery_order CHECK(listing_id<>"
            + id
            + ")");
    assertThrows(
        IllegalStateException.class,
        () -> trading.create(buyer, id, 1, UUID.randomUUID().toString()));
    assertEquals(ordersBefore, scalar("SELECT COUNT(*) FROM trade_order"));
    assertEquals(photosBefore, scalar("SELECT COUNT(*) FROM order_photo"));
    assertEquals("AVAILABLE", catalog.get(id).status());
  }

  @Test
  void galleryWriteFailureRollsBackChangedCoverAndVersion() {
    long id = withdrawn();
    update(
        "ALTER TABLE listing_photo ADD CONSTRAINT reject_gallery_photo"
            + " CHECK(image_path<>'assets/images/coffee.jpg')");
    assertThrows(
        IllegalStateException.class,
        () ->
            listings.resubmitGallery(
                seller,
                id,
                2,
                draft(),
                new GalleryUpdate(List.of(), List.of("assets/images/coffee.jpg"), List.of())));
    assertEquals(SIX, photos(id));
    assertEquals(SIX.get(0), catalog.get(id).image());
    assertEquals(1, catalog.get(id).contentVersion());
  }

  @Test
  void consistencyLocatesMissingCoverAndNonContiguousSnapshot() {
    long id = publish(SIX);
    approve(id);
    long order = trading.create(buyer, id, 1, UUID.randomUUID().toString());
    update("DELETE FROM listing_photo WHERE listing_id=? AND position=0", id);
    update("DELETE FROM order_photo WHERE order_id=? AND position=2", order);
    var findings = db.snapshot(c -> new ConsistencyChecks().inspect(c, LocalDateTime.now(CLOCK)));
    assertEquals(23, findings.size());
    assertTrue(
        findings.stream()
            .anyMatch(
                f ->
                    "listing-gallery".equals(f.code())
                        && "ERROR".equals(f.severity())
                        && f.samples().contains("#" + id)));
    assertTrue(
        findings.stream()
            .anyMatch(
                f ->
                    "order-gallery".equals(f.code())
                        && "ERROR".equals(f.severity())
                        && f.samples().contains("#" + order)));
  }
}
