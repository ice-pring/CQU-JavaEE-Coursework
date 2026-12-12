package labgate.cli;

import java.util.List;

/** 所有实际动画帧必须保持等宽，避免终端换行导致锚点漂移与菜单覆盖。 */
public final class StartupPresentationTest {
  private StartupPresentationTest() {}

  public static boolean verify() {
    boolean contacted = false,
        focused = false,
        impacted = false,
        settled = false,
        sparksSeen = false;
    for (StartupScreen.Step step : StartupScreen.timeline()) {
      if (step.contact()) {
        if (!step.pose().latched()) return false;
        contacted = true;
      }
      if (step.pose().focus() > 0) {
        if (!contacted || !step.pose().latched()) return false;
        focused = true;
      }
      if (step.pose().burst() > 0) {
        if (!contacted || !focused) return false;
        impacted = true;
      }
      if (impacted
          && step.pose().afterImpact()
          && step.pose().travel() == 0
          && step.pose().focus() == 0
          && step.minimumHold()) settled = true;
      if (step.pose().travel() > 0
          && step.pose().reveal() == 0
          && (!settled || step.pose().focus() != 0)) return false;
      if (step.pose().sparkAge() >= 0 && step.pose().sparkAge() < 1) {
        if (!contacted
            || !step.pose().latched()
            || step.pose().afterImpact()
            || step.pose().travel() != 0) return false;
        sparksSeen = true;
      }
    }
    if (!contacted || !focused || !settled || !sparksSeen) return false;
    for (int[] size :
        List.of(new int[] {60, 20}, new int[] {80, 25}, new int[] {108, 36}, new int[] {120, 60})) {
      StartupArtwork.Layout layout = StartupArtwork.layout(size[0], size[1]);
      var unlocked = new StartupArtwork.Pose(0, 2, 0, 0, false, 0, 0);
      var prematureFocus = new StartupArtwork.Pose(0, 2, 0, 0, false, 0, 1);
      if (!StartupArtwork.frame(layout, unlocked)
          .equals(StartupArtwork.frame(layout, prematureFocus))) return false;
      if (!StartupArtwork.frame(layout, unlocked)
          .equals(StartupArtwork.frame(layout, unlocked.withSparks(.25)))) return false;
      var finished = new StartupArtwork.Pose(0, 0, 1, 1, false);
      if (!StartupArtwork.frame(layout, finished)
          .equals(StartupArtwork.frame(layout, finished.afterFlash().withTrail(.8)))) return false;
      int keyholeRow = (int) Math.round(1 + 29 * (layout.rows() * 2 - 2.0) / 39) / 2;
      var contact = new StartupArtwork.Pose(0, 0, 0, 0, false, 0, 0);
      if (!StartupArtwork.frame(layout, contact).lines().get(keyholeRow).contains("\u001b[97;107m"))
        return false;
      if (StartupArtwork.frame(layout, unlocked).lines().get(keyholeRow).contains("\u001b[97;107m"))
        return false;
      for (StartupScreen.Step step : StartupScreen.timeline()) {
        StartupArtwork.Frame frame = StartupArtwork.frame(layout, step.pose());
        if (frame.lines().size() != layout.rows()) return false;
        for (String row : frame.lines()) {
          String plain = row.replaceAll("\u001b\\[[0-?]*[ -/]*[@-~]", "");
          if (DisplayWidth.of(plain) != layout.columns() + 2) return false;
          if (DisplayWidth.of(plain) >= size[0]) return false;
        }
      }
      var last = StartupScreen.timeline().get(StartupScreen.timeline().size() - 1);
      String plain =
          StartupArtwork.frame(layout, last.pose())
              .ansi()
              .replaceAll("\u001b\\[[0-?]*[ -/]*[@-~]", "");
      if (!plain.contains("校园实验室权限与借用") || !plain.contains("用户 · 角色 · 权限 · 资源")) return false;
      if (layout.rows() + 9 > size[1]) return false;
    }
    return true;
  }
}
