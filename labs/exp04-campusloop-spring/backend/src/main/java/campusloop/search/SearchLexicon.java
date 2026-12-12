package campusloop.search;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

// 本地商品词典；每行是一组等价叫法，单独一词则用于保护商品专名的分词边界。
final class SearchLexicon {
  record Hit(int length, List<String> forms) {}

  private record Entry(String spelling, List<String> forms) {}

  private final List<Entry> entries;

  private SearchLexicon(List<Entry> entries) {
    this.entries = List.copyOf(entries);
  }

  // 启动时读取本地同义词表，检索请求复用同一份词表。
  static SearchLexicon load() {
    var stream = SearchLexicon.class.getResourceAsStream("/search/catalog-terms.tsv");
    if (stream == null) throw new IllegalStateException("缺少商品搜索词典");
    Map<String, List<String>> assigned = new HashMap<>();
    List<Entry> entries = new ArrayList<>();
    try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      for (String line; (line = reader.readLine()) != null; ) {
        if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
        var unique = new LinkedHashSet<String>();
        for (String spelling : line.split("\t", -1)) {
          String normalized = SearchText.normalize(spelling);
          if (normalized.isEmpty()) throw new IllegalStateException("搜索词典中存在空词条");
          unique.add(normalized);
        }
        List<String> forms = List.copyOf(unique);
        for (String spelling : forms) {
          if (assigned.putIfAbsent(spelling, forms) != null)
            throw new IllegalStateException("搜索词典存在重复或冲突词条：" + spelling);
          entries.add(new Entry(spelling, forms));
        }
      }
    } catch (IOException error) {
      throw new IllegalStateException("读取商品搜索词典失败", error);
    }
    // 先识别完整商品名称，再处理短词，避免把“笔记本电脑”切成含义不同的词组。
    entries.sort(
        Comparator.comparingInt((Entry entry) -> entry.spelling().length())
            .reversed()
            .thenComparing(Entry::spelling));
    return new SearchLexicon(entries);
  }

  Hit at(String text, int offset) {
    for (var entry : entries) {
      String word = entry.spelling();
      int end = offset + word.length();
      if (!text.startsWith(word, offset)) continue;
      // 英文词保留单词边界，例如bike不能扩展bikeshare中的一段字母。
      if (latinWord(word.charAt(0)) && offset > 0 && latinWord(text.charAt(offset - 1))) continue;
      if (latinWord(word.charAt(word.length() - 1))
          && end < text.length()
          && latinWord(text.charAt(end))) continue;
      return new Hit(word.length(), entry.forms());
    }
    return null;
  }

  private static boolean latinWord(char value) {
    return value >= 'a' && value <= 'z' || value >= '0' && value <= '9' || value == '_';
  }
}
