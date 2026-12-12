package labgate.cli;

import java.util.ArrayList;
import java.util.List;

/** 将两行像素合并为一个终端字符，绘制锁体、冲击效果与启动字标。 */
final class StartupArtwork {
  private static final int CLEAR = 0, CYAN = 1, WHITE = 2, SHADE = 3, BLACK = 4, RGB = 1 << 24;
  private static final String ESC = "\u001b[";
  private static final String[] COLORS = {"39", "36", "97", "90", "30"};
  private static final String[] BACKGROUNDS = {"49", "46", "107", "100", "40"};
  private static final String[] LARGE = {
    "10000/10000/10000/10000/10000/10000/11111",
    "01110/10001/10001/11111/10001/10001/10001",
    "11110/10001/10001/11110/10001/10001/11110",
    "01111/10000/10000/10111/10001/10001/01110",
    "01110/10001/10001/11111/10001/10001/10001",
    "11111/00100/00100/00100/00100/00100/00100",
    "11111/10000/10000/11110/10000/10000/11111"
  };
  private static final String[] SMALL = {
    "100/100/100/100/111", "010/101/111/101/101", "110/101/110/101/110",
    "011/100/101/101/011", "010/101/111/101/101", "111/010/010/010/010",
    "111/100/110/100/111"
  };

  record Layout(int columns, int rows, int lockColumn, int textColumn, boolean compact) {
    int titleWidth() {
      return compact ? 27 : 41;
    }

    int titleRow() {
      return Math.max(0, (rows - (compact ? 9 : 10)) / 2);
    }
  }

  /** turn 为锁梁转角；trailTravel 是前一运动采样；sparkAge 仅在 0..1 内绘制扣紧火花。 */
  record Pose(
      double turn,
      double lift,
      double travel,
      double reveal,
      boolean inverted,
      int burst,
      double focus,
      double trailTravel,
      double sparkAge,
      boolean afterImpact) {
    Pose(double turn, double lift, double travel, double reveal, boolean inverted) {
      this(turn, lift, travel, reveal, inverted, 0, 0);
    }

    Pose(double turn, double lift, double travel, double reveal, boolean inverted, int burst) {
      this(turn, lift, travel, reveal, inverted, burst, 0);
    }

    Pose(
        double turn,
        double lift,
        double travel,
        double reveal,
        boolean inverted,
        int burst,
        double focus) {
      this(turn, lift, travel, reveal, inverted, burst, focus, travel, -1, false);
    }

    Pose withSparks(double age) {
      return new Pose(
          turn, lift, travel, reveal, inverted, burst, focus, trailTravel, age, afterImpact);
    }

    Pose withTrail(double previousTravel) {
      return new Pose(
          turn,
          lift,
          travel,
          reveal,
          inverted,
          burst,
          focus,
          previousTravel,
          sparkAge,
          afterImpact);
    }

    Pose afterFlash() {
      return new Pose(
          turn, lift, travel, reveal, inverted, burst, focus, trailTravel, sparkAge, true);
    }

    boolean latched() {
      return turn == 0 && lift == 0;
    }
  }

  record Caption(int row, int column, String text, int ink) {}

  record Frame(List<String> lines) {
    Frame {
      lines = List.copyOf(lines);
    }

    String ansi() {
      return String.join("\r\n", lines) + "\r\n";
    }
  }

  private StartupArtwork() {}

  static Layout layout(int terminalColumns, int terminalRows) {
    int columns = Math.max(48, Math.min(100, terminalColumns - 4));
    int rows = Math.max(9, Math.min(14, terminalRows - 13));
    boolean compact = columns < 73 || rows < 11;
    int lockWidth = compact ? 23 : 28;
    int gap = compact ? 3 : 4;
    int titleWidth = compact ? 27 : 41;
    int start = Math.max(0, (columns - lockWidth - gap - titleWidth) / 2);
    return new Layout(columns, rows, start + lockWidth / 2, start + lockWidth + gap, compact);
  }

  static Frame frame(Layout layout, Pose pose) {
    Canvas c = new Canvas(layout.columns(), layout.rows() * 2);
    double baseScale = (c.height - 2.0) / 39.0;
    double focus = pose.latched() ? pose.focus() : 0;
    double scale = baseScale * (1 + .10 * focus);
    double keyholeY = 1 + 29 * baseScale;
    double position =
        layout.columns() / 2.0 + (layout.lockColumn() - layout.columns() / 2.0) * pose.travel();
    // 平移时整体对齐像素，避免左右边缘分别取整导致锁体宽度忽大忽小。
    double center = Math.round(position);
    if (pose.afterImpact()
        && focus == 0
        && pose.travel() > 0
        && pose.travel() < 1
        && pose.trailTravel() < pose.travel()) {
      double previousPosition =
          layout.columns() / 2.0
              + (layout.lockColumn() - layout.columns() / 2.0) * pose.trailTravel();
      Canvas trail = new Canvas(c.width, c.height);
      lock(trail, Math.round(previousPosition), baseScale, keyholeY, pose);
      c.over(trail, Math.min(.18, Math.max(0, previousPosition - position) * .06));
    }
    if (pose.burst() > 0)
      burst(c, projectX(23, center, scale), projectY(29, scale, keyholeY), pose.burst());
    if (pose.burst() == 0 && focus > 0 && focus < 1) {
      // 像素取整会让小幅缩放整圈跳变；对两端轮廓的边缘颜色连续插值。
      Canvas original = new Canvas(c.width, c.height);
      Canvas focused = new Canvas(c.width, c.height);
      lock(original, center, baseScale, keyholeY, pose);
      lock(focused, center, baseScale * 1.10, keyholeY, pose);
      c.blend(original, focused, focus);
    } else {
      lock(c, center, scale, keyholeY, pose);
    }
    if (pose.latched()
        && !pose.afterImpact()
        && pose.burst() == 0
        && pose.travel() == 0
        && pose.sparkAge() >= 0
        && pose.sparkAge() < 1) sparks(c, center, scale, keyholeY, pose.sparkAge());
    List<Caption> captions = new ArrayList<>();
    if (pose.reveal() > 0) {
      title(c, layout, pose.reveal());
      int row = layout.titleRow() + (layout.compact() ? 4 : 5);
      if (pose.reveal() >= .38) caption(captions, layout, row, "校园实验室权限与借用", WHITE);
      if (pose.reveal() >= .65)
        caption(captions, layout, row + 2, layout.compact() ? "授权有据，操作留痕。" : "让授权有据，让操作留痕。", CYAN);
      if (pose.reveal() >= .86) caption(captions, layout, row + 4, "用户 · 角色 · 权限 · 资源", SHADE);
    }
    return c.render(captions);
  }

  private static void caption(List<Caption> captions, Layout l, int row, String text, int ink) {
    int column = l.textColumn() + Math.max(0, (l.titleWidth() - DisplayWidth.of(text)) / 2);
    captions.add(new Caption(row, column, text, ink));
  }

  private static void lock(Canvas c, double center, double scale, double keyholeY, Pose p) {
    int ink = p.inverted() ? BLACK : p.burst() > 0 ? WHITE : CYAN;
    int steel = p.inverted() ? BLACK : WHITE;
    if (p.inverted() && p.burst() == 0) {
      int left = projectX(9, center, scale), right = projectX(37, center, scale);
      c.rounded(left, projectY(4, scale, keyholeY), right, projectY(39, scale, keyholeY), WHITE);
    }
    // 锁梁绕固定腿旋转，端点与弧线一起投影到画布。
    List<double[]> path = new ArrayList<>();
    path.add(new double[] {16, 26});
    path.add(new double[] {16, 14 - p.lift()});
    for (int i = 0; i <= 28; i++) {
      double a = Math.PI - Math.PI * i / 28;
      path.add(new double[] {23 + 7 * Math.cos(a), 14 - p.lift() - 7 * Math.sin(a)});
    }
    path.add(new double[] {30, 23 - p.lift()});
    int[] previous = null;
    for (int i = 0; i < path.size(); i++) {
      double[] point = path.get(i);
      double distance = point[0] - 16;
      double x = 16 + distance * Math.cos(p.turn());
      double y = point[1] + distance * Math.sin(p.turn()) * .15;
      int[] projected = {projectX(x, center, scale), projectY(y, scale, keyholeY)};
      if (i == path.size() - 1 && p.turn() == 0 && p.lift() > 0) {
        // 未扣紧时至少保留一像素缝隙，避免取整让画面提前看起来已经闭合。
        projected[1] = Math.min(projected[1], projectY(23, scale, keyholeY) - 2);
      }
      if (previous != null) c.line(previous[0], previous[1], projected[0], projected[1], steel);
      previous = projected;
    }
    // 锁体后绘制，遮住插入的锁腿；底边与右边以留白形成克制的像素厚度。
    int left = projectX(12, center, scale), right = projectX(34, center, scale);
    int top = projectY(23, scale, keyholeY), bottom = projectY(37, scale, keyholeY);
    c.rounded(left, top, right, bottom, ink);
    if (!p.inverted() && p.burst() == 0) {
      c.line(right, top + 2, right, bottom - 2, SHADE);
      c.line(left + 2, bottom, right - 2, bottom, SHADE);
    }
    int cx = projectX(23, center, scale), cy = projectY(29, scale, keyholeY);
    boolean lockedHighlight = !p.afterImpact() && p.burst() == 0 && p.travel() == 0 && p.latched();
    int cutout = p.inverted() || lockedHighlight ? WHITE : BLACK;
    // 用规则排列的像素绘制钥匙孔，保持各终端下的轮廓一致。
    c.pixel(cx, cy - 1, cutout);
    c.line(cx - 1, cy, cx + 1, cy, cutout);
    c.pixel(cx, cy + 1, cutout);
    c.pixel(cx, cy + 2, cutout);
  }

  private static void burst(Canvas c, int cx, int cy, int phase) {
    boolean inverted = phase % 2 == 1;
    int background = inverted ? WHITE : BLACK;
    int foreground = inverted ? BLACK : WHITE;
    c.fill(background);
    double expansion = 1 + (phase - 1) * .055;
    double rotation = (phase % 2 == 0 ? 1 : -1) * Math.PI / 48;
    double[] radii = {54, 43, 29, 18};
    // 四个交替填色的尖角轮廓形成两层冲击带，扩大层间留白。
    for (int layer = 0; layer < radii.length; layer++) {
      int[] xs = new int[24], ys = new int[24];
      for (int i = 0; i < xs.length; i++) {
        double angle = i * Math.PI / 12 + rotation;
        double radius = radii[layer] * expansion * (i % 2 == 0 ? 1 : .74);
        xs[i] = (int) Math.round(cx + Math.cos(angle) * radius);
        ys[i] = (int) Math.round(cy + Math.sin(angle) * radius * .44 * c.height / 28);
      }
      c.polygon(xs, ys, layer % 2 == 0 ? foreground : background);
    }
    c.vignette(cx, cy);
  }

  private static void sparks(Canvas c, double center, double scale, double keyholeY, double age) {
    double[][] velocities = {{13, -15}, {19, -5}, {11, 8}, {-5, -16}, {-18, 7}};
    int amber = RGB | 0xFFD48A;
    double glow = Math.pow(1 - age, .35);
    for (double[] velocity : velocities) {
      for (int tail = 1; tail >= 0; tail--) {
        double t = Math.max(0, age - tail * .10);
        int x = projectX(30 + velocity[0] * t, center, scale);
        int y = projectY(23 + velocity[1] * t + 7 * t * t, scale, keyholeY);
        if (tail == 0 && velocity[0] < 0 && velocity[1] > 0) {
          // 左下火花掠过青色锁体，用一像素暗边分开亮芯与底色。
          c.paint(x + 1, y + 1, BLACK, glow * .70);
          c.paint(x - 1, y, amber, glow * .45);
          c.paint(x, y - 1, amber, glow * .45);
        }
        c.paint(x, y, tail == 0 ? WHITE : amber, glow * (tail == 0 ? 1 : .85));
      }
    }
    if (age < .2)
      c.paint(
          projectX(30, center, scale), projectY(23, scale, keyholeY), WHITE, .9 * (1 - age / .2));
  }

  private static int projectX(double x, double center, double scale) {
    return (int) Math.round(center + (x - 23) * scale);
  }

  private static int projectY(double y, double scale, double keyholeY) {
    return (int) Math.round(keyholeY + (y - 29) * scale);
  }

  private static void title(Canvas c, Layout l, double reveal) {
    String[] glyphs = l.compact() ? SMALL : LARGE;
    int glyphWidth = l.compact() ? 3 : 5;
    int visible = (int) Math.ceil(l.titleWidth() * Math.min(1, reveal));
    int active = reveal >= 1 ? -1 : visible / (glyphWidth + 1);
    int phase = visible % (glyphWidth + 1);
    for (int letter = 0; letter < glyphs.length; letter++) {
      String[] lines = glyphs[letter].split("/");
      int bounce = letter == active && phase < glyphWidth ? 1 : 0;
      for (int y = 0; y < lines.length; y++) {
        for (int x = 0; x < glyphWidth; x++) {
          int column = letter * (glyphWidth + 1) + x;
          if (column < visible && lines[y].charAt(x) == '1')
            c.pixel(
                l.textColumn() + column,
                l.titleRow() * 2 + y + bounce,
                letter == active ? CYAN : WHITE);
        }
      }
    }
  }

  private static int rgb(int ink) {
    return switch (ink) {
      case CLEAR, BLACK -> 0x0B0E13;
      case CYAN -> 0x64D2DF;
      case WHITE -> 0xF2F6FA;
      case SHADE -> 0x8193A5;
      default -> ink & 0xFFFFFF;
    };
  }

  private static String colorCode(int ink, boolean background) {
    if ((ink & RGB) == 0) return (background ? BACKGROUNDS : COLORS)[ink];
    return (background ? "48;2;" : "38;2;")
        + ((ink >> 16) & 255)
        + ";"
        + ((ink >> 8) & 255)
        + ";"
        + (ink & 255);
  }

  private static int mix(int a, int b, double weight) {
    if (a == b || weight <= 0) return a;
    if (weight >= 1) return b;
    int from = rgb(a), to = rgb(b), mixed = RGB;
    for (int shift = 16; shift >= 0; shift -= 8) {
      int channel =
          (int) Math.round(((from >> shift) & 255) * (1 - weight) + ((to >> shift) & 255) * weight);
      mixed |= channel << shift;
    }
    return mixed;
  }

  private static final class Canvas {
    final int width, height;
    final int[][] pixels;

    Canvas(int width, int height) {
      this.width = width;
      this.height = height;
      pixels = new int[height][width];
    }

    void pixel(int x, int y, int ink) {
      if (x >= 0 && x < width && y >= 0 && y < height) pixels[y][x] = ink;
    }

    void fill(int ink) {
      for (int[] row : pixels) java.util.Arrays.fill(row, ink);
    }

    void blend(Canvas original, Canvas focused, double weight) {
      for (int y = 0; y < height; y++)
        for (int x = 0; x < width; x++)
          pixels[y][x] = mix(original.pixels[y][x], focused.pixels[y][x], weight);
    }

    void paint(int x, int y, int ink, double opacity) {
      if (x >= 0 && x < width && y >= 0 && y < height)
        pixels[y][x] = mix(pixels[y][x], ink, opacity);
    }

    void over(Canvas source, double opacity) {
      for (int y = 0; y < height; y++)
        for (int x = 0; x < width; x++)
          if (source.pixels[y][x] != CLEAR) paint(x, y, source.pixels[y][x], opacity);
    }

    void vignette(int cx, int cy) {
      double rx = width * .48, ry = height * .88;
      for (int y = 0; y < height; y++)
        for (int x = 0; x < width; x++) {
          if (pixels[y][x] != WHITE) continue;
          double dx = (x - cx) / rx, dy = (y - cy) / ry;
          double distance = dx * dx + dy * dy;
          if (distance > 1) pixels[y][x] = BLACK;
          else if (distance > .60) pixels[y][x] = SHADE;
        }
    }

    void polygon(int[] xs, int[] ys, int ink) {
      for (int y = 0; y < height; y++)
        for (int x = 0; x < width; x++) {
          boolean inside = false;
          for (int i = 0, j = xs.length - 1; i < xs.length; j = i++)
            if ((ys[i] > y) != (ys[j] > y)
                && x < (double) (xs[j] - xs[i]) * (y - ys[i]) / (ys[j] - ys[i]) + xs[i])
              inside = !inside;
          if (inside) pixel(x, y, ink);
        }
    }

    void line(int x0, int y0, int x1, int y1, int ink) {
      int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0);
      int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
      int error = dx + dy;
      while (true) {
        pixel(x0, y0, ink);
        if (x0 == x1 && y0 == y1) break;
        int twice = 2 * error;
        if (twice >= dy) {
          error += dy;
          x0 += sx;
        }
        if (twice <= dx) {
          error += dx;
          y0 += sy;
        }
      }
    }

    void rounded(int left, int top, int right, int bottom, int ink) {
      for (int y = top; y <= bottom; y++) {
        int inset = y == top || y == bottom ? 2 : y == top + 1 || y == bottom - 1 ? 1 : 0;
        for (int x = left + inset; x <= right - inset; x++) pixel(x, y, ink);
      }
    }

    Frame render(List<Caption> captions) {
      List<String> lines = new ArrayList<>();
      for (int row = 0; row < height / 2; row++) {
        Caption caption = null;
        for (Caption candidate : captions) if (candidate.row() == row) caption = candidate;
        StringBuilder s = new StringBuilder("  ");
        int previousTop = -1, previousBottom = -1;
        for (int x = 0; x < width; x++) {
          if (caption != null && x == caption.column()) {
            s.append(ESC).append(COLORS[caption.ink()]).append(";49m").append(caption.text());
            x += DisplayWidth.of(caption.text()) - 1;
            previousTop = previousBottom = -1;
            continue;
          }
          int top = pixels[row * 2][x], bottom = pixels[row * 2 + 1][x];
          int foreground = top == CLEAR ? bottom : top;
          int background = top == bottom ? top : top == CLEAR ? CLEAR : bottom;
          if (foreground != previousTop || background != previousBottom) {
            s.append(ESC)
                .append(colorCode(foreground, false))
                .append(';')
                .append(colorCode(background, true))
                .append('m');
            previousTop = foreground;
            previousBottom = background;
          }
          // 上、下像素分别映射前景和背景；空像素保持终端自己的背景。
          s.append(top == bottom ? ' ' : top == CLEAR ? '▄' : '▀');
        }
        lines.add(s.append(ESC).append("0m").append(ESC).append('K').toString());
      }
      return new Frame(lines);
    }
  }
}
