package cn.cqupulse.export;

import cn.cqupulse.api.ApiException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 新闻导出策略注册表与 O(1) 路由器（Registry / Strategy 模式）。
 * 启动时按小写格式键注册全部 {@link ArticleExporter} 实现，替代硬编码分支并对外暴露可用格式自省。
 */
public final class ArticleExporterRegistry {
  private final Map<String, ArticleExporter> exporters = new LinkedHashMap<>();

  public ArticleExporterRegistry(List<ArticleExporter> implementations) {
    for (ArticleExporter exporter : implementations) {
      exporters.put(exporter.format().toLowerCase(Locale.ROOT), exporter);
    }
  }

  /** 按格式键解析导出策略；为空默认回退 {@code csv}，未注册格式抛出 HTTP 400。 */
  public ArticleExporter resolve(String format) {
    String key = (format == null || format.isBlank()) ? "csv" : format.trim().toLowerCase(Locale.ROOT);
    ArticleExporter exporter = exporters.get(key);
    if (exporter == null) {
      throw new ApiException(400, "UNSUPPORTED_EXPORT_FORMAT",
          "不支持的导出格式：" + format + "，当前支持：" + String.join(", ", exporters.keySet()));
    }
    return exporter;
  }

  /** 返回按注册顺序排列的已支持格式不可变列表。 */
  public List<String> supportedFormats() {
    return List.copyOf(exporters.keySet());
  }
}
