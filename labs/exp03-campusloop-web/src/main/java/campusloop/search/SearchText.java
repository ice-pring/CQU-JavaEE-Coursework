package campusloop.search;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

// 查询与商品派生列共用规范化规则，统一全半角、大小写和连续空白。
public final class SearchText {
  private static final Pattern SPACES = Pattern.compile("[\\p{javaWhitespace}\\p{Z}]+");

  private SearchText() {}

  public static String normalize(String text) {
    return SPACES
        .matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT))
        .replaceAll(" ")
        .trim();
  }
}
