package campusloop.application;

import java.util.Set;

public record PageRequest(int page, int size) {
  public static final int DEFAULT_SIZE = 20;
  private static final Set<Integer> SIZES = Set.of(DEFAULT_SIZE, 50, 100);

  public PageRequest {
    if (page < 1 || page > 100_000) throw new BusinessException(400, "页码超出范围。");
    if (!SIZES.contains(size)) throw new BusinessException(400, "每页条数只支持20、50或100。");
  }

  public long pages(long total) {
    return total == 0 ? 1 : 1 + (total - 1) / size;
  }

  // 删除末页记录或从旧链接进入时，从同一查询快照回落到最后一个有效页。
  public int current(long total) {
    return (int) Math.min(page, pages(total));
  }

  // 根据已经校正的页码计算 SQL 偏移量，第一页从零开始。
  public long offset(int current) {
    return (long) (current - 1) * size;
  }
}
