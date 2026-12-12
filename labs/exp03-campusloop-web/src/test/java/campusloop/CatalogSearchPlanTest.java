package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.search.CatalogSearch;
import campusloop.search.SearchText;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// 检索计划覆盖自然中文、同义词边界、字面型号和并发请求间的隔离。
final class CatalogSearchPlanTest {
  @Test
  void normalizesWidthsCaseAndUnicodeWhitespace() {
    assertEquals("usb-c 相机", SearchText.normalize("  ＵＳＢ－Ｃ\u3000相机\u00a0\n"));
    assertEquals("i相机", SearchText.normalize("Ⅰ相机"));
  }

  @Test
  void segmentsOrdinaryChineseOutsideProductLexicon() {
    assertEquals(List.of(List.of("校园"), List.of("日常")), CatalogSearch.parse("校园日常").terms());
  }

  @Test
  void aliasesWorkInsideChineseCompoundsAndAcrossLanguages() {
    var shortName = CatalogSearch.parse("微单相机").terms();
    assertEquals(shortName, CatalogSearch.parse("微单照相机").terms());
    assertEquals(shortName, CatalogSearch.parse("微单 CAMERA").terms());
    assertEquals(2, shortName.size());
    assertTrue(shortName.get(1).containsAll(List.of("相机", "照相机", "camera")));
  }

  @Test
  void multiwordAliasAndRepeatedEquivalentWordsStayOneConcept() {
    assertEquals(CatalogSearch.parse("移动电源").terms(), CatalogSearch.parse("POWER   BANK").terms());
    assertEquals(1, CatalogSearch.parse("单车 自行车 bike BICYCLE").terms().size());
    assertEquals(CatalogSearch.parse("笔记本电脑").terms(), CatalogSearch.parse("LAPTOP").terms());
  }

  @Test
  void englishAliasesRespectWordBoundariesAndProductNamesKeepTheirMeaning() {
    assertEquals(List.of(List.of("bikeshare")), CatalogSearch.parse("bikeshare").terms());
    assertEquals(List.of(List.of("电脑包")), CatalogSearch.parse("电脑包").terms());
    assertNotEquals(CatalogSearch.parse("笔记本").terms(), CatalogSearch.parse("laptop").terms());
  }

  @Test
  void keepsModelsWildcardsAndPunctuationLiteral() {
    var plan = CatalogSearch.parse("照相机50%_! Kit");
    assertTrue(plan.terms().contains(List.of("50%_!")));
    assertTrue(plan.terms().contains(List.of("kit")));
    assertEquals(
        List.of(List.of("usb-c"), List.of("2.4ghz")), CatalogSearch.parse("ＵＳＢ－Ｃ 2.4GHz").terms());
    assertEquals("照相机50%_! kit", plan.phrase());
  }

  @ParameterizedTest
  @ValueSource(strings = {"%", "_", "!!!", "☃", "𠀀"})
  void nonblankUnrecognizedInputNeverBecomesUnrestricted(String keyword) {
    assertFalse(CatalogSearch.parse(keyword).terms().isEmpty());
  }

  @Test
  void whitespaceHasNoTermsAndPlansAreImmutable() {
    assertTrue(CatalogSearch.parse("　\n\t").terms().isEmpty());
    var terms = CatalogSearch.parse("蓝牙 耳机").terms();
    assertThrows(UnsupportedOperationException.class, () -> terms.add(List.of("其他")));
    assertThrows(UnsupportedOperationException.class, () -> terms.get(0).add("其他"));
  }

  @Test
  void concurrentQueriesDoNotShareTokenizerState() throws Exception {
    var pool = Executors.newFixedThreadPool(4);
    try {
      List<Callable<CatalogSearch>> requests =
          java.util.stream.IntStream.range(0, 20)
              .mapToObj(
                  index ->
                      (Callable<CatalogSearch>)
                          () -> CatalogSearch.parse(index % 2 == 0 ? "校园日常 相机" : "BICYCLE 校园日常"))
              .toList();
      var results = pool.invokeAll(requests);
      for (int index = 0; index < results.size(); index++)
        assertEquals(
            CatalogSearch.parse(index % 2 == 0 ? "校园日常 相机" : "BICYCLE 校园日常"),
            results.get(index).get());
    } finally {
      pool.shutdownNow();
    }
  }
}
