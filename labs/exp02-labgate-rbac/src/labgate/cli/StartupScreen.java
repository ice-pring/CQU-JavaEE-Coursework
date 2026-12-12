package labgate.cli;

import java.util.ArrayList;
import java.util.List;

/** 在启动入口播放一次展示，支持完整静帧和终端能力降级。 */
public final class StartupScreen {
  private static final String ESC = "\u001b";
  private static final StartupArtwork.Pose FINISHED = new StartupArtwork.Pose(0, 0, 1, 1, false);

  private enum Beat {
    NONE,
    CONTACT,
    SETTLED
  }

  record Step(StartupArtwork.Pose pose, int millis, Beat beat) {
    Step(StartupArtwork.Pose pose, int millis) {
      this(pose, millis, Beat.NONE);
    }

    boolean contact() {
      return beat == Beat.CONTACT;
    }

    boolean minimumHold() {
      return beat != Beat.NONE;
    }
  }

  private StartupScreen() {}

  public static void show(ConsoleView view, boolean demo, boolean noAnimation) {
    if (view.style.enabled()) {
      StartupArtwork.Layout layout = StartupArtwork.layout(view.width, view.height);
      if (noAnimation || Thread.currentThread().isInterrupted()) {
        System.out.println();
        System.out.print(StartupArtwork.frame(layout, FINISHED).ansi());
      } else {
        animate(layout);
      }
    } else {
      view.title("LabGate  /  校园实验室权限与借用");
      view.line("让授权有据，让操作留痕。");
      view.line("用户 · 角色 · 权限 · 资源");
    }
    view.line(
        demo ? view.style.gold("演示空间 · 与正式数据隔离 · 菜单 2 查看账号") : view.style.dim("正式空间 · 首次运行需建立管理员"));
  }

  private static void animate(StartupArtwork.Layout layout) {
    // 先留出完整区域再保存锚点，滚动不会让保存的起点漂移；每帧整批输出。
    System.out.print(System.lineSeparator().repeat(layout.rows() + 1));
    System.out.print(ESC + "[" + layout.rows() + "A\r" + ESC + "7" + ESC + "[?25l");
    long deadline = System.nanoTime();
    try {
      for (Step step : timeline()) {
        deadline += step.millis() * 1_000_000L;
        // 扣紧触点与恢复后的停顿都必须展示，不因机器较慢而跳过。
        if (System.nanoTime() >= deadline
            && !step.minimumHold()
            && step.pose().burst() == 0
            && step.millis() < 90) continue;
        System.out.print(ESC + "8" + StartupArtwork.frame(layout, step.pose()).ansi());
        System.out.flush();
        long remaining = deadline - System.nanoTime();
        if (step.minimumHold()) remaining = Math.max(remaining, step.millis() * 1_000_000L);
        if (step.pose().burst() > 0) remaining = Math.max(remaining, 20_000_000L);
        if (Thread.currentThread().isInterrupted()) break;
        if (remaining > 0) {
          try {
            Thread.sleep(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            break;
          }
        }
      }
    } finally {
      System.out.print(ESC + "8" + StartupArtwork.frame(layout, FINISHED).ansi());
      System.out.print(ESC + "[0m" + ESC + "[?25h");
      System.out.flush();
    }
  }

  static List<Step> timeline() {
    List<Step> frames = new ArrayList<>();
    frames.add(step(Math.PI, 4, 0, 0, false, 140));
    for (int i = 1; i <= 20; i++) {
      double p = smooth(i / 20.0);
      frames.add(step(Math.PI * (1 - p), 4, 0, 0, false, 20));
    }
    // 下压期间保持原尺寸和黑色锁孔；先扣紧，再触发点亮与聚焦。
    int closingMotionMillis = 208;
    for (int elapsed = 0; elapsed < closingMotionMillis; elapsed += 16) {
      double progress = smooth(elapsed / (double) closingMotionMillis);
      frames.add(
          new Step(
              new StartupArtwork.Pose(0, 4 * (1 - progress), 0, 0, false, 0, 0),
              Math.min(16, closingMotionMillis - elapsed)));
    }
    frames.add(
        new Step(new StartupArtwork.Pose(0, 0, 0, 0, false, 0, 0).withSparks(0), 24, Beat.CONTACT));
    for (int i = 1; i <= 8; i++)
      frames.add(
          new Step(
              new StartupArtwork.Pose(0, 0, 0, 0, false, 0, smooth(i / 8.0))
                  .withSparks((24 + (i - 1) * 16) / 120.0),
              16));
    frames.add(new Step(new StartupArtwork.Pose(0, 0, 0, 0, false, 0, 1), 40));
    for (int i = 1; i <= 2; i++)
      frames.add(new Step(new StartupArtwork.Pose(0, 0, 0, 0, i == 1, i, 1), i == 1 ? 55 : 60));
    // 冲击后先在原地恢复，再停顿；左移只使用原尺寸。
    for (int i = 1; i <= 8; i++)
      frames.add(
          new Step(
              new StartupArtwork.Pose(0, 0, 0, 0, false, 0, 1 - smooth(i / 8.0)).afterFlash(), 16));
    frames.add(
        new Step(new StartupArtwork.Pose(0, 0, 0, 0, false, 0, 0).afterFlash(), 100, Beat.SETTLED));
    for (int i = 1; i <= 24; i++) {
      double p = smooth(i / 24.0);
      double previous = smooth(Math.max(0, i - 2) / 24.0);
      frames.add(
          new Step(
              new StartupArtwork.Pose(0, 0, p, 0, false, 0, 0).afterFlash().withTrail(previous),
              18));
    }
    for (int i = 1; i <= 28; i++) frames.add(step(0, 0, 1, i / 28.0, false, 15));
    frames.add(new Step(FINISHED, 100));
    return List.copyOf(frames);
  }

  private static Step step(
      double turn, double lift, double travel, double reveal, boolean inverted, int millis) {
    return new Step(new StartupArtwork.Pose(turn, lift, travel, reveal, inverted), millis);
  }

  private static double smooth(double p) {
    return p * p * (3 - 2 * p);
  }
}
