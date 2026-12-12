package campusloop.application;

import campusloop.authorization.*;
import campusloop.domain.Listing;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Set;

// 商品内容、售卖状态、处理记录与通知意图同事务提交；竞争统一从商品行开始。
public final class ListingService {
  private final Database database;
  private final Clock clock;
  private final campusloop.reliability.NotificationEvents notifications;

  public ListingService(Database database, Clock clock) {
    this(database, clock, new campusloop.reliability.NotificationEvents(database, clock));
  }

  public ListingService(
      Database database, Clock clock, campusloop.reliability.NotificationEvents notifications) {
    this.database = database;
    this.clock = clock;
    this.notifications = notifications;
  }

  public long publish(long actor, ListingDraft draft, String image) {
    return publish(AccessSubject.assigned(actor), draft, image);
  }

  public long publish(AccessSubject subject, ListingDraft draft, String image) {
    if (image == null || image.isBlank()) throw new BusinessException(422, "请选择商品封面。");
    return publishGallery(subject, draft, java.util.List.of(image));
  }

  // 图集校验后与商品一起写入待审核状态；独立审核通过后才进入公开集市。
  // 商品记录、图集顺序和初始审核事件属于同一次业务提交。
  public long publishGallery(
      AccessSubject subject, ListingDraft draft, java.util.List<String> suppliedImages) {
    long actor = subject.userId();
    var images = GalleryUpdate.validate(suppliedImages);
    String image = images.get(0);
    return database.transaction(
        new AuthorizedActionProxy<>(
            subject,
            Permission.LISTING_PUBLISH,
            AccessTarget.draft(actor, draft.campus()),
            connection -> {
              requireTrading(connection, actor);
              LocalDateTime now = LocalDateTime.now(clock);
              long id =
                  Sql.insert(
                      connection,
                      "INSERT INTO"
                          + " listing(title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at,delivery_modes,model)"
                          + " VALUES(?,?,?,?,?,?,?,?,?,?,?,'PENDING_REVIEW',?,?,?)",
                      draft.title(),
                      draft.category(),
                      draft.campus(),
                      draft.pickup(),
                      draft.price(),
                      draft.price(),
                      draft.condition(),
                      draft.defects(),
                      draft.description(),
                      image,
                      actor,
                      now,
                      draft.deliveryModes(),
                      draft.model());
              campusloop.persistence.GalleryStore.replace(connection, id, images);
              event(
                  connection,
                  id,
                  actor,
                  "submit",
                  "提交商品审核",
                  "商品信息已提交，等待独立审核。",
                  "",
                  "PENDING_REVIEW",
                  1);
              return id;
            },
            clock));
  }

  public void withdraw(long actor, long id, int version) {
    withdraw(AccessSubject.assigned(actor), id, version);
  }

  public void withdraw(AccessSubject subject, long id, int version) {
    long actor = subject.userId();
    database.transaction(
        connection -> {
          var user = CatalogRepository.user(connection, actor);
          if (!user.enabled()) throw new BusinessException(403, "当前账号已停用。");
          Listing listing = owned(connection, id, actor, version);
          return new AuthorizedActionProxy<>(
                  subject,
                  Permission.LISTING_EDIT,
                  AccessTarget.listing(listing),
                  c -> {
                    if (!Set.of("AVAILABLE", "PENDING_REVIEW").contains(listing.status()))
                      throw new BusinessException(409, "当前商品状态已更新，请查看最新的管理操作。");
                    Sql.update(
                        connection,
                        "UPDATE listing SET status='WITHDRAWN',row_version=row_version+1 WHERE"
                            + " id=?",
                        id);
                    event(
                        connection,
                        id,
                        actor,
                        "withdraw",
                        "卖家撤回商品",
                        "商品已下架，可以修改后重新提交审核。",
                        listing.status(),
                        "WITHDRAWN",
                        listing.contentVersion());
                    return null;
                  },
                  clock)
              .run(connection);
        });
  }

  // 仅删除已下架商品；保留主键及版本快照，历史订单、审核记录和咨询仍可关联。
  public void delete(AccessSubject subject, long id, int version) {
    long actor = subject.userId();
    database.transaction(
        connection -> {
          Listing listing = owned(connection, id, actor, version);
          return new AuthorizedActionProxy<>(
                  subject,
                  Permission.LISTING_EDIT,
                  AccessTarget.listing(listing),
                  c -> {
                    if (!"WITHDRAWN".equals(listing.status()))
                      throw new BusinessException(409, "请先下架商品，再删除。");
                    Sql.update(
                        c, "UPDATE listing SET status='DELETED',row_version=row_version+1 WHERE id=?", id);
                    event(
                        c,
                        id,
                        actor,
                        "delete",
                        "卖家删除商品",
                        "已从发布列表移除，历史业务记录保留。",
                        "WITHDRAWN",
                        "DELETED",
                        listing.contentVersion());
                    return null;
                  },
                  clock)
              .run(connection);
        });
  }

  public void resubmit(
      long actor, long id, int version, ListingDraft draft, String replacementImage) {
    resubmit(AccessSubject.assigned(actor), id, version, draft, replacementImage);
  }

  public void resubmit(
      AccessSubject subject, long id, int version, ListingDraft draft, String replacementImage) {
    resubmitGallery(subject, id, version, draft, replacementImage, null);
  }

  public void resubmitGallery(
      AccessSubject subject, long id, int version, ListingDraft draft, GalleryUpdate update) {
    resubmitGallery(subject, id, version, draft, null, update);
  }

  // 先核对归属和页面版本，再替换内容及图集，并推进内容版本进入重新审核。
  private void resubmitGallery(
      AccessSubject subject,
      long id,
      int version,
      ListingDraft draft,
      String replacementImage,
      GalleryUpdate update) {
    long actor = subject.userId();
    database.transaction(
        connection -> {
          requireTrading(connection, actor);
          Listing listing = owned(connection, id, actor, version);
          return new AuthorizedActionProxy<>(
                  subject,
                  Permission.LISTING_EDIT,
                  AccessTarget.listing(listing),
                  c -> {
                    // 编辑后可能改到另一个校区，按新校区重新核对发布范围。
                    AccessControl.require(
                        c,
                        subject,
                        Permission.LISTING_PUBLISH,
                        AccessTarget.draft(actor, draft.campus()));
                    if (!"WITHDRAWN".equals(listing.status()))
                      throw new BusinessException(409, "请先撤回商品，再修改并重新提交审核。");
                    // 旧订单使用独立快照，编辑只替换当前商品的图集和展示资料。
                    var current =
                        campusloop.persistence.GalleryStore.listing(c, id, listing.image());
                    var images =
                        update != null
                            ? update.resolve(current)
                            : replacementImage == null
                                ? current
                                : GalleryUpdate.validate(java.util.List.of(replacementImage));
                    // 第一张照片同步为封面，保证列表和详情选中的是同一张图。
                    String image = images.get(0);
                    Sql.update(
                        connection,
                        "UPDATE listing SET"
                            + " title=?,category=?,campus=?,pickup_point=?,price=?,original_price=?,condition_grade=?,defects=?,description=?,image_path=?,status='PENDING_REVIEW',content_version=content_version+1,row_version=row_version+1,published_at=?,delivery_modes=?,model=?"
                            + " WHERE id=?",
                        draft.title(),
                        draft.category(),
                        draft.campus(),
                        draft.pickup(),
                        draft.price(),
                        draft.price(),
                        draft.condition(),
                        draft.defects(),
                        draft.description(),
                        image,
                        LocalDateTime.now(clock),
                        draft.deliveryModes(),
                        draft.model(),
                        id);
                    campusloop.persistence.GalleryStore.replace(c, id, images);
                    event(
                        connection,
                        id,
                        actor,
                        "resubmit",
                        "修改后重新提交",
                        "已提交更新后的商品内容，等待重新审核。",
                        "WITHDRAWN",
                        "PENDING_REVIEW",
                        listing.contentVersion() + 1);
                    return null;
                  },
                  clock)
              .run(connection);
        });
  }

  public void review(
      long actor,
      long id,
      int rowVersion,
      int contentVersion,
      String decision,
      String suppliedReason) {
    review(AccessSubject.assigned(actor), id, rowVersion, contentVersion, decision, suppliedReason);
  }

  // 审核绑定行版本与内容版本，防止旧审核页处理卖家已经修改或撤回的商品。
  public void review(
      AccessSubject subject,
      long id,
      int rowVersion,
      int contentVersion,
      String decision,
      String suppliedReason) {
    long actor = subject.userId();
    if (decision == null || !Set.of("approve", "reject").contains(decision))
      throw new BusinessException(400, "请选择审核结果。");
    String reason = suppliedReason == null ? "" : suppliedReason.strip();
    if (reason.length() > 500 || ("reject".equals(decision) && reason.isEmpty()))
      throw new BusinessException(422, "退回时请填写具体修改建议，处理说明最多500个字。");
    String explanation = reason.isEmpty() ? "商品信息与瑕疵声明已核对，审核通过。" : reason;
    database.transaction(
        connection -> {
          Listing listing = CatalogRepository.get(connection, id, true);
          return new AuthorizedActionProxy<>(
                  subject,
                  Permission.REVIEW_WRITE,
                  AccessTarget.listing(listing),
                  c -> {
                    AccessControl.require(
                        c, subject, Permission.REVIEW_READ, AccessTarget.listing(listing));
                    if (listing.sellerId() == actor)
                      throw new BusinessException(403, "请由另一位审核员审核本人发布的商品。");
                    if (!"PENDING_REVIEW".equals(listing.status())
                        || listing.rowVersion() != rowVersion
                        || listing.contentVersion() != contentVersion)
                      throw new BusinessException(409, "商品内容或审核状态已更新，请重新查看后处理。");
                    if ("approve".equals(decision)) requireTrading(connection, listing.sellerId());
                    String next = "approve".equals(decision) ? "AVAILABLE" : "WITHDRAWN";
                    String label = "approve".equals(decision) ? "审核通过" : "退回修改";
                    Sql.update(
                        connection,
                        "UPDATE listing SET status=?,row_version=row_version+1 WHERE id=?",
                        next,
                        id);
                    long sourceEvent =
                        event(
                            connection,
                            id,
                            actor,
                            decision,
                            label,
                            explanation,
                            listing.status(),
                            next,
                            listing.contentVersion());
                    notifications.append(
                        connection,
                        "LISTING_" + decision.toUpperCase(java.util.Locale.ROOT),
                        "LISTING",
                        id,
                        sourceEvent,
                        "商品" + label + " · " + listing.title(),
                        explanation,
                        LocalDateTime.now(clock),
                        listing.sellerId());
                    return null;
                  },
                  clock)
              .run(connection);
        });
    notifications.deliverSoon();
  }

  // 在商品行锁内检查所有权与版本，使撤回、编辑和下单对同一件商品顺序生效。
  private static Listing owned(Connection connection, long id, long actor, int version)
      throws SQLException {
    Listing listing = CatalogRepository.get(connection, id, true);
    if (listing.sellerId() != actor) throw new BusinessException(404, "这件商品暂时找不到了。");
    if ("SOLD".equals(listing.status())) throw new BusinessException(409, "商品已完成交易，发布内容已锁定。");
    if (listing.rowVersion() != version) throw new BusinessException(409, "商品状态已经更新，请刷新后继续。");
    return listing;
  }

  // 发布和重新上架等写操作以当前交易资格为准，账户状态变化后旧页面需重新确认。
  private static void requireTrading(Connection connection, long actor) throws SQLException {
    var user = CatalogRepository.user(connection, actor);
    if (!user.enabled() || user.frozen()) throw new BusinessException(403, "当前账号暂停新增交易，可继续处理已有订单。");
  }

  private long event(
      Connection connection,
      long id,
      long actor,
      String action,
      String label,
      String reason,
      String from,
      String to,
      int contentVersion)
      throws SQLException {
    return Sql.insert(
        connection,
        "INSERT INTO"
            + " listing_event(listing_id,actor_id,action,label,reason,from_status,to_status,content_version,created_at)"
            + " VALUES(?,?,?,?,?,?,?,?,?)",
        id,
        actor,
        action,
        label,
        reason,
        from,
        to,
        contentVersion,
        LocalDateTime.now(clock));
  }
}
