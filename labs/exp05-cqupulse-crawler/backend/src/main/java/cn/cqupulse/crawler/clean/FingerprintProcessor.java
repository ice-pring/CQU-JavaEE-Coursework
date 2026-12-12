package cn.cqupulse.crawler.clean;

import cn.cqupulse.search.ChineseTokenizer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 清洗责任链第 5 环：多维内容指纹计算器（GoF 责任链模式 — ConcreteHandler）。
 * 依赖第 4 环产出的 {@code plainText}，依次生成归一化标题、SHA-256 精确指纹与 64 位 SimHash 语义指纹，
 * 分别支撑全库精确去重/原文修订检测以及跨站微调转载的近重复归并。
 */
public final class FingerprintProcessor implements ArticleProcessor {
  private final ChineseTokenizer tokenizer;

  public FingerprintProcessor(ChineseTokenizer tokenizer) {
    this.tokenizer = tokenizer;
  }

  @Override
  public String name() {
    return "FingerprintProcessor";
  }

  @Override
  public void process(CleaningContext context) {
    String normTitle = normalizeTitle(context.parsed().title());
    context.setNormalizedTitle(normTitle);

    String fingerprintSource = normTitle + "\n" + context.plainText();
    context.setContentSha256(sha256(fingerprintSource));

    List<String> tokens = tokenizer.tokenize(context.parsed().title() + " " + context.plainText());
    context.setSimhash64(computeSimHash64(tokens));
  }

  /** 标题归一化：小写化并剥离空白与中英文标点，消除跨站转载的格式差异。 */
  public static String normalizeTitle(String title) {
    if (title == null) return "";
    return title.toLowerCase(Locale.ROOT)
        .replaceAll("[\\s\\p{Punct}，。！？；：“”‘’（）【】《》、—·|｜]", "")
        .trim();
  }

  /** 计算 UTF-8 文本的小写 64 字符十六进制 SHA-256 摘要。 */
  public static String sha256(String text) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception ex) {
      throw new IllegalStateException("SHA-256 不可用", ex);
    }
  }

  /**
   * 基于 Charikar 算法计算 64 位 SimHash 语义指纹（空列表返回 {@code 0L}）。
   * 每个词项按 64 位截断哈希逐位投票（重复词项多次累加，天然等价于词频加权），最终按符号位降维。
   */
  public static long computeSimHash64(List<String> tokens) {
    if (tokens == null || tokens.isEmpty()) return 0L;
    int[] weights = new int[64];
    for (String token : tokens) {
      long hash = sha256Hash64(token);
      for (int bit = 0; bit < 64; bit++) {
        if (((hash >>> bit) & 1L) == 1L) weights[bit]++;
        else weights[bit]--;
      }
    }
    long simhash = 0L;
    for (int bit = 0; bit < 64; bit++) {
      if (weights[bit] > 0) simhash |= (1L << bit);
    }
    return simhash;
  }

  /** 计算两枚 64 位 SimHash 指纹的海明距离（范围 [0, 64]，0 表示完全一致）。 */
  public static int hammingDistance(long a, long b) {
    return Long.bitCount(a ^ b);
  }

  /** 取词项 SHA-256 前 8 字节作为 64 位特征哈希，相较 {@link String#hashCode()} 具备更好雪崩性与位独立性。 */
  private static long sha256Hash64(String token) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] digest = md.digest(token.getBytes(StandardCharsets.UTF_8));
      long h = 0L;
      for (int i = 0; i < 8; i++) {
        h = (h << 8) | (digest[i] & 0xffL);
      }
      return h;
    } catch (Exception ex) {
      throw new IllegalStateException("SHA-256 不可用", ex);
    }
  }
}
