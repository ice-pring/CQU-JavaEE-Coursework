package cn.cqupulse.crawler.event;

import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.search.LuceneSearchIndex;

/**
 * Apache Lucene BM25 倒排索引增量同步观察者（GoF 观察者模式 — ConcreteObserver）。
 * 监听 {@code ARTICLE_INSERTED}/{@code ARTICLE_UPDATED} 逐篇回查并调用 {@link LuceneSearchIndex#upsert}
 * （每次写入即刷新 NRT {@code DirectoryReader} 实现即时可检，并每 20 篇自动段提交）；
 * 收到 {@code COMPLETE} 时调用 {@link LuceneSearchIndex#flushCommit()} 批量提交尾部未落段的 {@code IndexWriter.commit()}。
 */
public final class LuceneIndexSyncListener implements CrawlEventListener {
  private final ArticleRepository articleRepository;
  private final LuceneSearchIndex luceneIndex;

  public LuceneIndexSyncListener(ArticleRepository articleRepository, LuceneSearchIndex luceneIndex) {
    this.articleRepository = articleRepository;
    this.luceneIndex = luceneIndex;
  }

  @Override
  public void onEvent(CrawlEvent event) {
    if (event == null) return;
    // 任务完成时批量提交尾部不足 20 篇的 IndexWriter.commit()（NRT Reader 已在每次 upsert 时刷新）
    if ("COMPLETE".equals(event.stage())) {
      luceneIndex.flushCommit();
      return;
    }
    if (event.targetUrl() == null) return;
    if (!"ARTICLE_INSERTED".equals(event.stage()) && !"ARTICLE_UPDATED".equals(event.stage())) return;
    try {
      // 约定 ARTICLE_INSERTED / ARTICLE_UPDATED 事件的 targetUrl 承载文章主键 ID
      long articleId = Long.parseLong(event.targetUrl().trim());
      articleRepository.findById(articleId).ifPresent(luceneIndex::upsert);
    } catch (NumberFormatException ignored) {
    }
  }
}
