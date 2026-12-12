package cn.cqupulse.search;

/**
 * 多条件新闻检索不可变查询值对象（GoF Builder 模式）。
 * 封装关键词、频道/站点/属性筛选与分页排序，构造时强制钳制分页边界（{@code page >= 1}，{@code size} ∈ {@code [1, 100]}）。
 */
public final class ArticleSearchQuery {
  private final String keyword;
  /** 频道过滤，默认 {@code "全部"} 表示不限 */
  private final String channel;
  /** 源站主机过滤，默认 {@code "ALL"} 表示聚合全站 */
  private final String host;
  private final boolean onlyAttachments;
  private final boolean onlyEvents;
  private final boolean onlyBookmarked;
  /** 书签归属键（登录读者 {@code user:{username}} 或匿名 {@code X-Client-Id}） */
  private final String clientId;
  /** 排序策略：{@code latest} / {@code relevance} / {@code event} / {@code oldest} / {@code merged} */
  private final String sort;
  /** 1-based 页码（钳制 {@code >= 1}） */
  private final int page;
  /** 每页条数（钳制在 {@code [1, 100]}） */
  private final int size;

  private ArticleSearchQuery(Builder b) {
    this.keyword = b.keyword;
    this.channel = b.channel;
    this.host = b.host;
    this.onlyAttachments = b.onlyAttachments;
    this.onlyEvents = b.onlyEvents;
    this.onlyBookmarked = b.onlyBookmarked;
    this.clientId = b.clientId;
    this.sort = b.sort;
    // 防御性分页边界钳制：避免页码 <= 0 或单页过大拖垮数据库 I/O
    this.page = Math.max(1, b.page);
    this.size = Math.max(1, Math.min(100, b.size));
  }

  public static Builder builder() {
    return new Builder();
  }

  public String keyword() { return keyword; }
  public String channel() { return channel; }
  public String host() { return host; }
  public boolean onlyAttachments() { return onlyAttachments; }
  public boolean onlyEvents() { return onlyEvents; }
  public boolean onlyBookmarked() { return onlyBookmarked; }
  public String clientId() { return clientId; }
  public String sort() { return sort; }
  public int page() { return page; }
  public int size() { return size; }

  /** {@link ArticleSearchQuery} 链式建造者，对字符串参数自动执行 null 兜底与 {@code trim()}。 */
  public static final class Builder {
    private String keyword = "";
    private String channel = "全部";
    private String host = "ALL";
    private boolean onlyAttachments;
    private boolean onlyEvents;
    private boolean onlyBookmarked;
    private String clientId = "";
    private String sort = "latest";
    private int page = 1;
    private int size = 12;

    public Builder keyword(String keyword) { this.keyword = keyword == null ? "" : keyword.trim(); return this; }
    public Builder channel(String channel) { this.channel = channel == null ? "全部" : channel.trim(); return this; }
    public Builder host(String host) { this.host = host == null ? "ALL" : host.trim(); return this; }
    public Builder onlyAttachments(boolean v) { this.onlyAttachments = v; return this; }
    public Builder onlyEvents(boolean v) { this.onlyEvents = v; return this; }
    public Builder onlyBookmarked(boolean v) { this.onlyBookmarked = v; return this; }
    public Builder clientId(String id) { this.clientId = id == null ? "" : id.trim(); return this; }
    public Builder sort(String sort) { this.sort = sort == null ? "latest" : sort.trim(); return this; }
    public Builder page(int page) { this.page = page; return this; }
    public Builder size(int size) { this.size = size; return this; }

    public ArticleSearchQuery build() {
      return new ArticleSearchQuery(this);
    }
  }
}
