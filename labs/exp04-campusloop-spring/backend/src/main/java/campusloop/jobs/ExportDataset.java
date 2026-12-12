package campusloop.jobs;

import java.time.LocalDateTime;
import java.util.List;

// 文件生成使用已授权的不可变行快照，释放数据库后再进行文件IO。
public record ExportDataset(
    List<String> headings, List<List<String>> rows, LocalDateTime sourceTime) {
  public ExportDataset {
    headings = List.copyOf(headings);
    rows = rows.stream().map(List::copyOf).toList();
  }
}
