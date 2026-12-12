package cn.cqupulse.crawler.event;

import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.ReaderRepository;

/**
 * 读者关键词订阅雷达观察者（GoF 观察者模式 — ConcreteObserver）。
 * 仅响应 {@code ARTICLE_INSERTED}（避免重复抓取或修订重复提醒），按事件承载的文章 ID 回查详情并触发全站订阅匹配。
 */
public final class SubscriptionAlertListener implements CrawlEventListener {
  private final ArticleRepository articleRepository;
  private final ReaderRepository readerRepository;

  public SubscriptionAlertListener(ArticleRepository articleRepository, ReaderRepository readerRepository) {
    this.articleRepository = articleRepository;
    this.readerRepository = readerRepository;
  }

  @Override
  public void onEvent(CrawlEvent event) {
    if (!"ARTICLE_INSERTED".equals(event.stage()) || event.targetUrl() == null) return;
    try {
      // 约定 ARTICLE_INSERTED 事件的 targetUrl 承载新文章主键 ID
      long articleId = Long.parseLong(event.targetUrl().trim());
      articleRepository.findById(articleId).ifPresent(article ->
          readerRepository.matchSubscriptionsForNewArticle(
              article.id(), article.channel(), article.title(), article.plainText()));
    } catch (NumberFormatException ignored) {
    }
  }
}
