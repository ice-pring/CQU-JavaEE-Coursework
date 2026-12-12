package labgate.cli;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import labgate.core.AppException;

public final class ConsoleView {
  private final BufferedReader input =
      new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
  public final TerminalStyle style;
  public final int width;
  public final int height;

  public ConsoleView(boolean noColor) {
    style = new TerminalStyle(noColor);
    int columns = 80;
    try {
      String raw = System.getenv("LABGATE_COLUMNS");
      if (raw != null) columns = Integer.parseInt(raw);
    } catch (NumberFormatException ignored) {
      columns = 80;
    }
    width = Math.max(60, Math.min(120, columns));
    int rows = 25;
    try {
      String raw = System.getenv("LABGATE_ROWS");
      if (raw != null) rows = Integer.parseInt(raw);
    } catch (NumberFormatException ignored) {
      rows = 25;
    }
    height = Math.max(20, Math.min(60, rows));
  }

  public String ask(String prompt) {
    System.out.print(style.cyan(prompt + "："));
    System.out.flush();
    try {
      while (true) {
        String s = input.readLine();
        if (s == null) throw new EndOfInput();
        s = s.strip();
        List<String> hints = s.equals("?") ? HelpCatalog.hint(prompt) : List.of();
        if (hints.isEmpty()) return s;
        line(style.dim("字段说明"));
        hints.forEach(this::paragraph);
        System.out.print(style.cyan(prompt + "："));
        System.out.flush();
      }
    } catch (IOException e) {
      throw new AppException("INPUT_ERROR", "无法读取终端输入。", e);
    }
  }

  public char[] password(String prompt) {
    Console c = System.console();
    if (c != null) {
      char[] p = c.readPassword("%s：", prompt);
      if (p == null) throw new EndOfInput();
      return p;
    }
    return ask(prompt + "（重定向输入）").toCharArray();
  }

  public boolean confirm(String text) {
    return ask(text + " [y/N]").equalsIgnoreCase("y");
  }

  public void title(String title) {
    System.out.println();
    System.out.println(style.cyan("  " + title));
    System.out.println(style.dim("  " + "─".repeat(Math.min(86, width - 4))));
  }

  public void page() {
    System.out.print(style.clearPage());
    System.out.println();
    line(style.dim("LabGate / 校园实验室权限与借用"));
  }

  public void line(String s) {
    System.out.println("  " + s);
  }

  public void success(String s) {
    System.out.println(style.good("  完成 · " + s));
  }

  public void error(String s) {
    System.out.println(style.bad("  提示 · " + s));
  }

  public void problem(AppException error) {
    error(
        error.getMessage()
            + " ["
            + error.code()
            + "]"
            + (error.reference().isEmpty() ? "" : " · 操作编号 " + error.reference()));
  }

  public void paragraph(String text) {
    DisplayWidth.wrap(text, width - 4).forEach(this::line);
  }

  public void table(String[] headers, int[] widths, List<String[]> rows) {
    table(headers, widths, rows, true);
  }

  public void compactTable(String[] headers, int[] widths, List<String[]> rows) {
    table(headers, widths, rows, false);
  }

  private void table(String[] headers, int[] widths, List<String[]> rows, boolean separators) {
    StringBuilder h = new StringBuilder("  ");
    for (int i = 0; i < headers.length; i++)
      h.append(DisplayWidth.fit(headers[i], widths[i])).append("  ");
    System.out.println(style.dim(h.toString()));
    System.out.println(
        style.dim("  " + "─".repeat(Arrays.stream(widths).sum() + 2 * (widths.length - 1))));
    if (rows.isEmpty()) {
      line(style.dim("暂无符合当前权限范围的记录。"));
      return;
    }
    for (int r = 0; r < rows.size(); r++) {
      StringBuilder s = new StringBuilder("  ");
      for (int i = 0; i < headers.length; i++)
        s.append(DisplayWidth.fit(rows.get(r)[i], widths[i])).append("  ");
      System.out.println(s);
      if (separators && r < rows.size() - 1)
        System.out.println(
            style.dim("  " + "┄".repeat(Arrays.stream(widths).sum() + 2 * (widths.length - 1))));
    }
  }

  public static final class EndOfInput extends RuntimeException {
    private static final long serialVersionUID = 1L;
  }
}
