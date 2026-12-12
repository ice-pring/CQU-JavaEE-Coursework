package cn.cqupulse.api;

import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.ReaderRepository;
import cn.cqupulse.persistence.ReaderRepository.AlertItem;
import cn.cqupulse.persistence.ReaderRepository.HistoryItem;
import cn.cqupulse.persistence.ReaderRepository.NoteItem;
import cn.cqupulse.persistence.ReaderRepository.Subscription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 读者个人空间 REST 控制器（{@code /api/reader/**}，仅允许 {@code ROLE_READER}/{@code ROLE_ADMIN}，写操作均需 CSRF）。
 * 所有读写统一取自认证上下文 {@code auth.getName()}，配合仓储层 {@code AND username = ?} 条件防止 IDOR 水平越权，
 * 覆盖个人统计、关键词订阅雷达、站内提醒、阅读足迹与文章批注。
 */
@RestController
@RequestMapping("/api/reader")
public final class ReaderController {
  /** 新增关键词订阅请求 DTO（{@code channel} 为空或 {@code "全部"} 时监听全校频道）。 */
  public record AddSubscriptionRequest(
      @NotBlank(message = "请输入订阅关键词") @Size(min = 2, max = 32, message = "关键词需 2~32 字") String keyword,
      String channel) {}

  /** 保存文章批注请求 DTO（内容为空白时语义等同于删除该篇笔记）。 */
  public record SaveNoteRequest(@Size(max = 2000, message = "笔记最多 2000 字") String content) {}

  private final ReaderRepository readerRepository;
  private final ArticleRepository articleRepository;

  public ReaderController(ReaderRepository readerRepository, ArticleRepository articleRepository) {
    this.readerRepository = readerRepository;
    this.articleRepository = articleRepository;
  }

  /** 获取当前读者的书签、订阅、未读提醒、笔记与历史汇总计数。 */
  @GetMapping("/summary")
  public Map<String, Long> summary(Authentication auth) {
    return readerRepository.summaryCounts(auth.getName());
  }

  /** 查询当前用户的全部关键词订阅规则（按创建倒序）。 */
  @GetMapping("/subscriptions")
  public List<Subscription> subscriptions(Authentication auth) {
    return readerRepository.listSubscriptions(auth.getName());
  }

  /**
   * 幂等新增关键词订阅并立即回扫近期最多 8 篇匹配文章生成首批站内提醒
   * （后续新入库文章由观察者 {@code SubscriptionAlertListener} 自动触发）。
   */
  @PostMapping("/subscriptions")
  public Map<String, Object> addSubscription(@Valid @RequestBody AddSubscriptionRequest req, Authentication auth) {
    return readerRepository.addSubscriptionAndBackfill(auth.getName(), req.keyword(), req.channel());
  }

  /** 按 {@code id + username} 双向约束删除当前用户的关键词订阅，防水平越权。 */
  @DeleteMapping("/subscriptions/{id}")
  public Map<String, Object> removeSubscription(@PathVariable long id, Authentication auth) {
    readerRepository.deleteSubscription(auth.getName(), id);
    return Map.of("deleted", true, "id", id);
  }

  /** 查询订阅命中站内提醒列表（未读优先、同类按最新倒序，上限 40 条）。 */
  @GetMapping("/alerts")
  public List<AlertItem> alerts(Authentication auth) {
    return readerRepository.listAlerts(auth.getName(), 40);
  }

  /** 将单条订阅提醒标记为已读（仓储层按 {@code username} 隔离防越权）。 */
  @PostMapping("/alerts/{id}/read")
  public Map<String, Object> readAlert(@PathVariable long id, Authentication auth) {
    readerRepository.markAlertRead(auth.getName(), id);
    return Map.of("read", true, "id", id);
  }

  /** 一键将当前用户全部未读订阅提醒标为已读。 */
  @PostMapping("/alerts/read-all")
  public Map<String, Object> readAllAlerts(Authentication auth) {
    readerRepository.markAllAlertsRead(auth.getName());
    return Map.of("readAll", true);
  }

  /** 获取当前用户最近浏览过的文章足迹（按浏览时间倒序，上限 30 条）。 */
  @GetMapping("/history")
  public List<HistoryItem> history(Authentication auth) {
    return readerRepository.listHistory(auth.getName(), 30);
  }

  /** 清空当前用户的全部阅读历史并返回实际删除行数。 */
  @DeleteMapping("/history")
  public Map<String, Object> clearHistory(Authentication auth) {
    int deleted = readerRepository.clearHistory(auth.getName());
    return Map.of("cleared", true, "deleted", deleted);
  }

  /**
   * 幂等记录或刷新文章阅读足迹（先校验文章存在以返回 404，避免暴露外键约束异常）。
   */
  @PostMapping("/history/{articleId}")
  public Map<String, Object> recordHistory(@PathVariable long articleId, Authentication auth) {
    articleRepository.findById(articleId)
        .orElseThrow(() -> new ApiException(404, "ARTICLE_NOT_FOUND", "文章不存在。"));
    readerRepository.recordHistory(auth.getName(), articleId);
    return Map.of("recorded", true, "articleId", articleId);
  }

  /** 获取当前用户的全部文章批注笔记（按最后更新倒序，上限 50 条）。 */
  @GetMapping("/notes")
  public List<NoteItem> notes(Authentication auth) {
    return readerRepository.listNotes(auth.getName(), 50);
  }

  /** 获取单篇文章的个人批注（无记录时返回空串而非 404，简化详情抽屉渲染）。 */
  @GetMapping("/notes/{articleId}")
  public Map<String, Object> getNote(@PathVariable long articleId, Authentication auth) {
    return Map.of("articleId", articleId,
        "content", readerRepository.getNote(auth.getName(), articleId).orElse(""));
  }

  /**
   * 新增、更新或清空（传入空白文本时自动删除记录）当前用户对指定文章的批注笔记；文章不存在返回 404。
   */
  @PutMapping("/notes/{articleId}")
  public Map<String, Object> saveNote(@PathVariable long articleId,
      @Valid @RequestBody SaveNoteRequest req, Authentication auth) {
    articleRepository.findById(articleId)
        .orElseThrow(() -> new ApiException(404, "ARTICLE_NOT_FOUND", "文章不存在。"));
    readerRepository.saveNote(auth.getName(), articleId, req.content());
    return Map.of("saved", true, "articleId", articleId);
  }
}
