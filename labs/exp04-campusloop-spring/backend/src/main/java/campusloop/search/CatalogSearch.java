package campusloop.search;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.apache.lucene.analysis.cn.smart.HMMChineseTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;

// 一次检索的不可变计划：词组之间取交集，同一词组的等价叫法取并集。
public record CatalogSearch(String phrase, List<List<String>> terms) {
  private static final SearchLexicon LEXICON = SearchLexicon.load();

  public CatalogSearch {
    terms = terms.stream().map(List::copyOf).toList();
  }

  // 先归一化并识别词典中的商品专名，再对剩余中文分词，保留同义词组的匹配关系。
  // 先规范化输入，再建立分词与同义词候选，供搜索 SQL 使用。
  public static CatalogSearch parse(String keyword) {
    String text = SearchText.normalize(keyword);
    var terms = new LinkedHashSet<List<String>>();
    int offset = 0;
    while (offset < text.length()) {
      if (text.charAt(offset) == ' ') {
        offset++;
        continue;
      }
      var hit = LEXICON.at(text, offset);
      if (hit != null) {
        terms.add(hit.forms());
        offset += hit.length();
        continue;
      }
      boolean chinese = han(text.codePointAt(offset));
      int end = offset + Character.charCount(text.codePointAt(offset));
      while (end < text.length()
          && text.charAt(end) != ' '
          && han(text.codePointAt(end)) == chinese
          && LEXICON.at(text, end) == null) end += Character.charCount(text.codePointAt(end));
      String segment = text.substring(offset, end);
      if (chinese) {
        for (String term : segment(segment)) terms.add(List.of(term));
      } else {
        // 型号、数字和用户输入的标点保持完整，%和_随后按字面值绑定到SQL。
        terms.add(List.of(segment));
      }
      offset = end;
    }
    return new CatalogSearch(text, List.copyOf(terms));
  }

  private static List<String> segment(String text) {
    List<String> result = new ArrayList<>();
    // 分词器按请求关闭，词典由Lucene共享；英文与型号由上面的字面分支处理。
    try (var tokenizer = new HMMChineseTokenizer()) {
      tokenizer.setReader(new StringReader(text));
      var term = tokenizer.addAttribute(CharTermAttribute.class);
      tokenizer.reset();
      while (tokenizer.incrementToken()) result.add(term.toString());
      tokenizer.end();
    } catch (IOException error) {
      throw new IllegalStateException("商品搜索分词失败", error);
    }
    return result;
  }

  private static boolean han(int codePoint) {
    return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN;
  }
}
