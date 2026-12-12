package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.application.CatalogQuery;
import campusloop.authorization.*;
import campusloop.domain.Listing;
import campusloop.domain.UserAccount;
import campusloop.search.CatalogSearch;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class CatalogRepository {
  private static final String SELECT =
      "SELECT l.*,u.display_name,u.avatar_color FROM listing l JOIN app_user u ON l.seller_id=u.id"
          + " ";
  private final Database database;

  public CatalogRepository(Database database) {
    this.database = database;
  }

  public List<Listing> find(CatalogQuery query, long actor) {
    return find(query, actor == 0 ? null : AccessSubject.assigned(actor));
  }

  public record Page(List<Listing> items, long total, int page, Set<Long> favorites) {
    public Page {
      items = List.copyOf(items);
      favorites = Set.copyOf(favorites);
    }
  }

  // 商品、数量、卖家资料和收藏标记在同一跨表快照中读取。
  // 在同一快照下取得本页、总数和收藏标记，避免翻页与卡片状态取自不同时间。
  public Page page(CatalogQuery query, AccessSubject subject, boolean allCandidates) {
    var search = CatalogSearch.parse(query.keyword());
    return database.snapshot(
        c -> {
          long total = allCandidates ? 0 : count(c, query, subject, search);
          int current = query.paging().current(total);
          List<Listing> items = select(c, query, subject, allCandidates, search, current);
          return new Page(items, allCandidates ? items.size() : total, current, favoriteIds(c, subject));
        });
  }

  public List<Listing> find(CatalogQuery query, AccessSubject subject) {
    var search = CatalogSearch.parse(query.keyword());
    return database.snapshot(c -> select(c, query, subject, false, search, query.paging().page()));
  }

  // 从全部在售的他人商品中抽取一件；有其他候选时避开刚展示的商品。
  // 抽取范围仍受集市权限、商品状态与隐藏偏好限制。
  public Optional<Listing> randomAvailable(AccessSubject subject, long previous) {
    return database.snapshot(
        c -> {
          try (var statement =
                  Sql.prepare(
                      c,
                      SELECT
                          + "WHERE l.status='AVAILABLE' AND l.seller_id<>? AND NOT EXISTS(SELECT 1"
                          + " FROM listing_hidden h WHERE h.user_id=? AND h.listing_id=l.id) ORDER"
                          + " BY CASE WHEN l.id=? THEN 1 ELSE 0 END,RAND() LIMIT 1",
                      subject.userId(),
                      subject.userId(),
                      previous);
              var rows = statement.executeQuery()) {
            return rows.next() ? Optional.of(map(rows)) : Optional.empty();
          }
        });
  }

  private static List<Listing> select(
      Connection c,
      CatalogQuery query,
      AccessSubject subject,
      boolean allCandidates,
      CatalogSearch search,
      int current)
      throws SQLException {
    List<Object> parameters = new ArrayList<>();
    String where = scopedWhere(c, query, subject, parameters, search);
    String sort =
        allCandidates
            ? "l.id"
            : switch (query.sort()) {
              case "price-low" -> "l.price ASC,l.id DESC";
              case "price-high" -> "l.price DESC,l.id DESC";
              case "relevance" -> CatalogSearchSql.relevance(search, parameters);
              default -> "l.published_at DESC,l.id DESC";
            };
    if (!allCandidates) {
      parameters.add(query.paging().size());
      parameters.add(query.paging().offset(current));
    }
    List<Listing> result = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                c,
                SELECT + where + " ORDER BY " + sort + (allCandidates ? "" : " LIMIT ? OFFSET ?"),
                parameters.toArray());
        var rows = statement.executeQuery()) {
      while (rows.next()) result.add(map(rows));
    }
    return List.copyOf(result);
  }

  public long count(CatalogQuery query, long actor) {
    return count(query, actor == 0 ? null : AccessSubject.assigned(actor));
  }

  public long count(CatalogQuery query, AccessSubject subject) {
    var search = CatalogSearch.parse(query.keyword());
    return database.snapshot(c -> count(c, query, subject, search));
  }

  private static long count(
      Connection c, CatalogQuery query, AccessSubject subject, CatalogSearch search)
      throws SQLException {
    List<Object> parameters = new ArrayList<>();
    String where = scopedWhere(c, query, subject, parameters, search);
    try (var statement =
            Sql.prepare(c, "SELECT COUNT(*) FROM listing l " + where, parameters.toArray());
        var rows = statement.executeQuery()) {
      rows.next();
      return rows.getLong(1);
    }
  }

  // 个人列表先验证使用资格，再组合业务筛选；数量和明细共用该范围构造。
  private static String scopedWhere(
      Connection c,
      CatalogQuery query,
      AccessSubject subject,
      List<Object> parameters,
      CatalogSearch search)
      throws SQLException {
    long actor = subject == null ? 0 : subject.userId();
    if (query.favorites() || query.mine()) {
      if (subject == null) throw new BusinessException(401, "登录后就能查看个人收藏与发布。");
      AccessControl.personal(c, subject);
    }
    String result = where(query, actor, parameters, search);
    if (query.mine()) {
      var scope =
          AccessControl.scope(
              c,
              subject,
              Permission.LISTING_READ,
              new ScopePolicies.Columns("l.seller_id", null, "l.campus", "l.id"));
      result += " AND " + scope.sql();
      parameters.addAll(scope.parameters());
    }
    return result;
  }

  // 集市展示在售商品；收藏保留公开的预订及成交商品，同时应用本人隐藏偏好。
  private static String where(
      CatalogQuery query, long actor, List<Object> parameters, CatalogSearch search) {
    // 收藏保留预订及成交后的商品；撤回和待审核内容继续遵循公开展示边界。
    StringBuilder sql =
        new StringBuilder(
            query.mine()
                ? "WHERE l.seller_id=? AND l.status<>'DELETED'"
                : query.favorites()
                    ? "WHERE l.status IN ('AVAILABLE','RESERVED','SOLD')"
                    : "WHERE l.status='AVAILABLE'");
    if (query.mine()) parameters.add(actor);
    if (!query.mine() && actor > 0) {
      sql.append(
          " AND NOT EXISTS(SELECT 1 FROM listing_hidden h WHERE h.user_id=? AND"
              + " h.listing_id=l.id)");
      parameters.add(actor);
    }
    // 偏好排序先排除本人，再计算数量、打分和分页。
    if ("preferred".equals(query.sort())) {
      sql.append(" AND l.seller_id<>?");
      parameters.add(actor);
    }
    if (!query.deliveryMethod().isEmpty()) {
      sql.append(" AND l.delivery_modes IN (?, 'BOTH')");
      parameters.add(query.deliveryMethod());
    }
    if (!search.terms().isEmpty())
      sql.append(" AND (").append(CatalogSearchSql.matches(search, parameters)).append(')');
    if (!query.category().isEmpty()) {
      sql.append(" AND l.category=?");
      parameters.add(query.category());
    }
    if (!query.campus().isEmpty()) {
      sql.append(" AND l.campus=?");
      parameters.add(query.campus());
    }
    if (query.budget() != null) {
      sql.append(" AND l.price<=?");
      parameters.add(query.budget());
    }
    if (!query.condition().isEmpty()) {
      sql.append(" AND l.condition_grade=?");
      parameters.add(query.condition());
    }
    if (query.favorites()) {
      sql.append(" AND EXISTS(SELECT 1 FROM favorite f WHERE f.listing_id=l.id AND f.user_id=?)");
      parameters.add(actor);
    }
    return sql.toString();
  }

  public Listing get(long id) {
    return database.read(connection -> get(connection, id, false));
  }

  public Listing visible(long id, AccessSubject subject) {
    return detail(id, subject).listing();
  }

  public record Detail(Listing listing, List<String> images) {}

  // 详情与有序图集在同一快照中装载，并按当前身份复核商品可见性。
  // 图集与商品内容在同一次读事务中取得。
  public Detail detail(long id, AccessSubject subject) {
    return database.snapshot(
        c -> {
          Listing listing = get(c, id, false);
          if (!AccessControl.listingVisible(c, subject, listing))
            throw new BusinessException(404, "这件商品暂时找不到了。");
          return new Detail(listing, GalleryStore.listing(c, id, listing.image()));
        });
  }

  // 匹配对完整候选集排序，再分页，保持全局排名语义。
  public List<Listing> candidates(CatalogQuery query, long actor) {
    return candidates(query, actor == 0 ? null : AccessSubject.assigned(actor));
  }

  public List<Listing> candidates(CatalogQuery query, AccessSubject subject) {
    var search = CatalogSearch.parse(query.keyword());
    return database.snapshot(c -> select(c, query, subject, true, search, 1));
  }

  public List<Listing> pending() {
    return database.read(
        connection -> {
          List<Listing> result = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      SELECT + "WHERE l.status='PENDING_REVIEW' ORDER BY l.published_at,l.id");
              var rows = statement.executeQuery()) {
            while (rows.next()) result.add(map(rows));
          }
          return List.copyOf(result);
        });
  }

  public java.util.Map<String, Object> pending(AccessSubject subject, int page) {
    return pending(subject, page, "");
  }

  public java.util.Map<String, Object> pending(AccessSubject subject, int page, String campus) {
    if (!java.util.Set.of("", "虎溪校区", "沙坪坝校区").contains(campus))
      throw new BusinessException(400, "请选择有效校区。");
    MemberRepository.page(page);
    return database.snapshot(
        c -> {
          var scope =
              AccessControl.scope(
                  c,
                  subject,
                  Permission.REVIEW_READ,
                  new ScopePolicies.Columns("l.seller_id", null, "l.campus", "l.id"));
          String where = " WHERE l.status='PENDING_REVIEW' AND " + scope.sql();
          List<Object> parameters = new ArrayList<>(scope.parameters());
          if (!campus.isEmpty()) {
            where += " AND l.campus=?";
            parameters.add(campus);
          }
          long total;
          try (var statement =
                  Sql.prepare(c, "SELECT COUNT(*) FROM listing l" + where, parameters.toArray());
              var rows = statement.executeQuery()) {
            rows.next();
            total = rows.getLong(1);
          }
          long pages = Math.max(1, (total + 9) / 10);
          int current = (int) Math.min(page, pages);
          parameters.add(10);
          parameters.add((current - 1) * 10);
          List<Listing> result = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      c,
                      SELECT + where + " ORDER BY l.published_at,l.id LIMIT ? OFFSET ?",
                      parameters.toArray());
              var rows = statement.executeQuery()) {
            while (rows.next()) result.add(map(rows));
          }
          return java.util.Map.of(
              "items", List.copyOf(result), "total", total, "page", current, "pages", pages);
        });
  }

  public Set<Long> favoriteIds(AccessSubject subject) {
    return database.snapshot(c -> favoriteIds(c, subject));
  }

  private static Set<Long> favoriteIds(Connection c, AccessSubject subject) throws SQLException {
    if (subject == null) return Set.of();
    PolicyState state = PolicyState.actor(c, subject.userId());
    if (!AccessControl.allows(state, subject, Permission.PERSONAL, AccessTarget.entryPoint()))
      return Set.of();
    Set<Long> result = new HashSet<>();
    try (var statement =
            Sql.prepare(c, "SELECT listing_id FROM favorite WHERE user_id=?", subject.userId());
        var rows = statement.executeQuery()) {
      while (rows.next()) result.add(rows.getLong(1));
    }
    return Set.copyOf(result);
  }

  public List<Listing> publicBySeller(long seller, long viewer) {
    return database.read(
        connection -> {
          List<Listing> result = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      SELECT
                          + "WHERE l.seller_id=? AND l.status='AVAILABLE' AND NOT EXISTS(SELECT 1"
                          + " FROM listing_hidden h WHERE h.user_id=? AND h.listing_id=l.id) ORDER"
                          + " BY l.published_at DESC,l.id DESC",
                      seller,
                      viewer);
              var rows = statement.executeQuery()) {
            while (rows.next()) result.add(map(rows));
          }
          return List.copyOf(result);
        });
  }

  public static Listing get(Connection connection, long id, boolean lock) throws SQLException {
    if (lock) {
      // 在H2中，带卖家资料的联表查询会额外锁住用户行。锁定商品后再读取展示资料，避免和地址簿锁互等。
      try (var guard = Sql.prepare(connection, "SELECT id FROM listing WHERE id=? FOR UPDATE", id);
          var rows = guard.executeQuery()) {
        if (!rows.next()) throw new BusinessException(404, "这件商品暂时找不到了。");
      }
    }
    try (var statement =
            Sql.prepare(connection, SELECT + "WHERE l.id=?", id);
        var rows = statement.executeQuery()) {
      if (!rows.next()) throw new BusinessException(404, "这件商品暂时找不到了。");
      return map(rows);
    }
  }

  public Set<Long> favoriteIds(long actor) {
    if (actor == 0) return Set.of();
    return database.read(
        connection -> {
          Set<Long> result = new HashSet<>();
          try (var statement =
                  Sql.prepare(
                      connection, "SELECT listing_id FROM favorite WHERE user_id=?", actor);
              var rows = statement.executeQuery()) {
            while (rows.next()) result.add(rows.getLong(1));
          }
          return Set.copyOf(result);
        });
  }

  public UserAccount user(long id) {
    return database.read(connection -> user(connection, id));
  }

  public static UserAccount user(Connection connection, long id) throws SQLException {
    try (var statement = Sql.prepare(connection, "SELECT * FROM app_user WHERE id=?", id);
        var rows = statement.executeQuery()) {
      if (!rows.next()) throw new BusinessException(401, "请重新登录后继续。");
      return new UserAccount(
          rows.getLong("id"),
          rows.getString("username"),
          rows.getString("display_name"),
          rows.getString("avatar_color"),
          rows.getString("campus"),
          rows.getBoolean("enabled"),
          rows.getBoolean("frozen"),
          rows.getString("account_kind"));
    }
  }

  static Listing map(ResultSet rows) throws SQLException {
    return new Listing(
        rows.getLong("id"),
        rows.getString("title"),
        rows.getString("category"),
        rows.getString("campus"),
        rows.getString("pickup_point"),
        rows.getBigDecimal("price"),
        rows.getBigDecimal("original_price"),
        rows.getString("condition_grade"),
        rows.getString("defects"),
        rows.getString("description"),
        rows.getString("image_path"),
        rows.getLong("seller_id"),
        rows.getString("display_name"),
        rows.getString("avatar_color"),
        rows.getString("status"),
        rows.getObject("published_at", java.time.LocalDateTime.class),
        rows.getInt("content_version"),
        rows.getInt("row_version"),
        rows.getString("delivery_modes"),
        rows.getString("model"));
  }
}
