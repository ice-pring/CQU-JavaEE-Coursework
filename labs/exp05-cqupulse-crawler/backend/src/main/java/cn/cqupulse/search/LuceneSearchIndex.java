package cn.cqupulse.search;

import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.persistence.ArticleRepository;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.ByteBuffersDirectory;

/**
 * 基于 Apache Lucene 9 + {@link SmartChineseAnalyzer} + {@link BM25Similarity} 的内存近实时（NRT）倒排检索引擎。
 * 支持启动期主键游标全量热重建、{@link #upsert(NewsArticle)} 即时刷新 NRT Reader 配合按批延迟 {@code commit}
 * （尾部由 {@link #flushCommit()} 落段）、多域加权 BM25 排序（标题 3.5x / 摘要 1.8x / 正文 1.0x）及读写锁并发控制。
 */
public final class LuceneSearchIndex implements AutoCloseable {
  private static final String F_ID = "id";
  private static final String F_TITLE = "title";
  private static final String F_SUMMARY = "summary";
  private static final String F_BODY = "body";
  private static final String F_CHANNEL = "channel";
  private static final String F_HOST = "host";

  /** Lucene 9 内存目录实现（替代已废弃的 RAMDirectory），重启时由 H2 热重建 */
  private final ByteBuffersDirectory directory = new ByteBuffersDirectory();
  private final SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();
  private final IndexWriter writer;
  private final ChineseTokenizer tokenizer;
  /** 读写锁：并发检索持读锁，重建/增量写/提交/关闭持写锁 */
  private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
  private DirectoryReader reader;
  /** 尚未 {@code writer.commit()} 的累计写入数（每 20 条批提交削峰） */
  private int pendingCommits = 0;

  /** 初始化内存目录、BM25 评分器与初始 NRT {@link DirectoryReader}。 */
  public LuceneSearchIndex(ChineseTokenizer tokenizer) {
    this.tokenizer = tokenizer;
    try {
      IndexWriterConfig cfg = new IndexWriterConfig(analyzer);
      cfg.setSimilarity(new BM25Similarity());
      this.writer = new IndexWriter(directory, cfg);
      // 首次提交生成 segments_N 元数据，避免打开空索引 Reader 时抛出 IndexNotFoundException
      this.writer.commit();
      this.reader = DirectoryReader.open(writer);
    } catch (IOException ex) {
      throw new IllegalStateException("初始化 Apache Lucene 倒排索引失败", ex);
    }
  }

  /** 使用默认批大小（500 条/批）从数据库全量重建倒排索引。 */
  public int rebuildFromRepository(ArticleRepository repo) {
    return rebuildFromRepository(repo, 500);
  }

  /**
   * 按主键游标（{@code id > lastId}）O(N) 分页遍历全表重建索引，避免 {@code OFFSET} 深分页开销与截断上限。
   * {@code batchSize} 内部钳制在 {@code [10, 2000]}。
   */
  public int rebuildFromRepository(ArticleRepository repo, int batchSize) {
    int safeBatch = Math.max(10, Math.min(2000, batchSize));
    lock.writeLock().lock();
    try {
      writer.deleteAll();
      long lastId = 0L;
      int total = 0;
      while (true) {
        // 按主键严格递增游标拉取，消除深分页扫描开销
        List<NewsArticle> batch = repo.findPageAfterId(lastId, safeBatch);
        if (batch.isEmpty()) break;
        for (NewsArticle a : batch) {
          writer.updateDocument(new Term(F_ID, String.valueOf(a.id())), toDocument(a));
          lastId = Math.max(lastId, a.id());
          total++;
        }
      }
      writer.commit();
      pendingCommits = 0;
      refreshReaderLocked();
      return total;
    } catch (IOException ex) {
      throw new IllegalStateException("重建 Lucene 倒排索引失败", ex);
    } finally {
      lock.writeLock().unlock();
    }
  }

  /**
   * 近实时（NRT）增量写入或覆盖单篇文档：每次调用均立刻刷新 NRT Reader 保证毫秒级可检，
   * 同时将较重的 {@code writer.commit()} 延迟至每累计 20 条更新触发一次。
   */
  public void upsert(NewsArticle article) {
    if (article == null || article.id() <= 0) return;
    lock.writeLock().lock();
    try {
      // 以主键 Term 原子删旧插新，兼容文章修订与重复同步
      writer.updateDocument(new Term(F_ID, String.valueOf(article.id())), toDocument(article));
      pendingCommits++;
      if (pendingCommits >= 20) {
        writer.commit();
        pendingCommits = 0;
      }
      // 每次写入即时切换 NRT Reader，无需等待批 commit 即可检索到最新文章
      refreshReaderLocked();
    } catch (IOException ex) {
      throw new IllegalStateException("增量更新 Lucene 索引失败: #" + article.id(), ex);
    } finally {
      lock.writeLock().unlock();
    }
  }

  /**
   * 强制提交尚未落段的微批增量更新并刷新 Reader，
   * 通常由采集任务结束事件调用，兜底批次尾部不足 20 条的缓冲写入。
   */
  public void flushCommit() {
    lock.writeLock().lock();
    try {
      if (pendingCommits > 0) {
        writer.commit();
        pendingCommits = 0;
        refreshReaderLocked();
      }
    } catch (IOException ex) {
      throw new IllegalStateException("提交 Lucene 批量索引失败", ex);
    } finally {
      lock.writeLock().unlock();
    }
  }

  /**
   * 多域加权 BM25 全文检索（{@code title^3.5} / {@code summary^1.8} / {@code body^1.0}），
   * 返回按得分降序排列的「文章 ID -> 保留两位小数 BM25 得分」有序映射。
   */
  public Map<Long, Double> searchBm25(String rawQuery, int topK) {
    if (rawQuery == null || rawQuery.isBlank()) return Map.of();
    List<String> tokens = tokenizer.tokenize(rawQuery);
    if (tokens.isEmpty()) return Map.of();

    BooleanQuery.Builder root = new BooleanQuery.Builder();
    for (String tk : tokens) {
      BooleanQuery.Builder perTerm = new BooleanQuery.Builder();
      // 多域差异化加权：标题 3.5x、摘要 1.8x、正文基准 1.0x
      perTerm.add(new BoostQuery(new TermQuery(new Term(F_TITLE, tk)), 3.5f), BooleanClause.Occur.SHOULD);
      perTerm.add(new BoostQuery(new TermQuery(new Term(F_SUMMARY, tk)), 1.8f), BooleanClause.Occur.SHOULD);
      perTerm.add(new TermQuery(new Term(F_BODY, tk)), BooleanClause.Occur.SHOULD);
      perTerm.setMinimumNumberShouldMatch(1);
      root.add(perTerm.build(), BooleanClause.Occur.SHOULD);
    }
    root.setMinimumNumberShouldMatch(1);

    lock.readLock().lock();
    try {
      if (reader == null || reader.numDocs() == 0) return Map.of();
      IndexSearcher searcher = new IndexSearcher(reader);
      searcher.setSimilarity(new BM25Similarity());
      TopDocs topDocs = searcher.search(root.build(), Math.max(1, topK));
      Map<Long, Double> scores = new LinkedHashMap<>();
      for (ScoreDoc sd : topDocs.scoreDocs) {
        Document doc = searcher.storedFields().document(sd.doc);
        long id = Long.parseLong(doc.get(F_ID));
        // 保留两位小数便于前端展示相关度徽章
        double rounded = Math.round(sd.score * 100.0) / 100.0;
        scores.put(id, rounded);
      }
      return scores;
    } catch (IOException ex) {
      throw new IllegalStateException("Lucene BM25 检索执行失败", ex);
    } finally {
      lock.readLock().unlock();
    }
  }

  /** 返回当前索引中的有效文档总数（供系统健康与监控接口展示）。 */
  public int indexedDocCount() {
    lock.readLock().lock();
    try {
      return reader == null ? 0 : reader.numDocs();
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * 须在写锁保护下调用：通过 {@link DirectoryReader#openIfChanged} 复用未变段，
   * 仅当确有增量更新时切换并关闭旧 Reader，避免句柄泄漏。
   */
  private void refreshReaderLocked() throws IOException {
    if (reader == null) {
      reader = DirectoryReader.open(writer);
      return;
    }
    DirectoryReader next = DirectoryReader.openIfChanged(reader, writer);
    if (next != null) {
      reader.close();
      reader = next;
    }
  }

  /**
   * 将 {@link NewsArticle} 映射为倒排文档：仅 {@code id} 启用 {@code Store.YES} 供回表，
   * 其余全文/过滤域不存储原文以最大限度节约内存。
   */
  private static Document toDocument(NewsArticle a) {
    Document doc = new Document();
    doc.add(new StringField(F_ID, String.valueOf(a.id()), Field.Store.YES));
    doc.add(new TextField(F_TITLE, a.title() == null ? "" : a.title(), Field.Store.NO));
    doc.add(new TextField(F_SUMMARY, a.summary() == null ? "" : a.summary(), Field.Store.NO));
    doc.add(new TextField(F_BODY, a.plainText() == null ? "" : a.plainText(), Field.Store.NO));
    doc.add(new StringField(F_CHANNEL, a.channel() == null ? "" : a.channel(), Field.Store.NO));
    doc.add(new StringField(F_HOST, a.host() == null ? "" : a.host(), Field.Store.NO));
    return doc;
  }

  /** 停机优雅释放 Reader、Writer、Analyzer 与内存目录。 */
  @Override
  public void close() {
    lock.writeLock().lock();
    try {
      if (reader != null) reader.close();
      writer.close();
      analyzer.close();
      directory.close();
    } catch (IOException ignored) {
    } finally {
      lock.writeLock().unlock();
    }
  }
}
