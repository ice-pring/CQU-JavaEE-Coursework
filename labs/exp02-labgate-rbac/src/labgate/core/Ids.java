package labgate.core;

import java.util.UUID;

public final class Ids {
  private Ids() {}

  public static String next(String prefix) {
    return prefix
        + UUID.randomUUID()
            .toString()
            .replace("-", "")
            .substring(0, 10)
            .toUpperCase(java.util.Locale.ROOT);
  }
}
