package campusloop.ui;

import campusloop.test.Assertions;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 覆盖用户确认的相对铰边、三面等分与底部角点，以及字符输出的兼容边界。 */
public final class StartupArtworkTest {
    private StartupArtworkTest() { }

    public static void oppositeRectangularFlapsMeetWhenClosedAndMoveOutward() {
        for (double angle : new double[] {0, 30, 75, StartupArtwork.OPEN_ANGLE}) {
            var flaps = StartupArtwork.flaps(angle);
            Assertions.equals(0.0, flaps[0][0].x(), "左上后侧铰边在x=0");
            Assertions.equals(0.0, flaps[0][1].x(), "同一片盖板的两个铰点同属左后边");
            Assertions.equals(1.0, flaps[1][0].x(), "右前侧铰边在相对的x=1");
            Assertions.equals(1.0, flaps[1][1].x(), "右盖不能移到相邻箱边");
            for (var flap : flaps) {
                var hinge = difference(flap[1], flap[0]);
                var side = difference(flap[3], flap[0]);
                near(0, dot(hinge, side), "盖板边相互垂直，保持矩形");
                near(1, Math.sqrt(dot(hinge, hinge)), "盖板长边沿完整箱边");
                near(.5, Math.sqrt(dot(side, side)), "每片盖板宽度为半个箱口");
            }
        }
        var closed = StartupArtwork.flaps(0);
        Assertions.equals(closed[0][2], closed[1][2], "两片自由边闭合时相遇");
        Assertions.equals(closed[0][3], closed[1][3], "自由边另一端也恰好相遇");
        var opened = StartupArtwork.flaps(StartupArtwork.OPEN_ANGLE);
        Assertions.isTrue(opened[0][3].x() < 0 && opened[1][3].x() > 1,
                "两片盖板分别朝箱体相对的外侧打开");
        Assertions.isTrue(opened[0][3].z() > 1 && opened[1][3].z() > 1, "盖板先抬起而非穿过箱身");
    }

    public static void threeVisibleFacesHaveEqualAreaAndOneLowestVertex() {
        var top = area(StartupArtwork.BACK, StartupArtwork.LEFT, StartupArtwork.FRONT, StartupArtwork.RIGHT);
        near(top, area(StartupArtwork.LEFT, StartupArtwork.FRONT, StartupArtwork.BOTTOM, StartupArtwork.BOTTOM_LEFT),
                "左面与顶面面积相等");
        near(top, area(StartupArtwork.RIGHT, StartupArtwork.FRONT, StartupArtwork.BOTTOM, StartupArtwork.BOTTOM_RIGHT),
                "右面与顶面面积相等");
        double bottom = StartupArtwork.project(StartupArtwork.BOTTOM).y();
        for (var point : new StartupArtwork.Point[] {StartupArtwork.BACK, StartupArtwork.LEFT, StartupArtwork.RIGHT,
                StartupArtwork.FRONT, StartupArtwork.BOTTOM_LEFT, StartupArtwork.BOTTOM_RIGHT}) {
            Assertions.isTrue(bottom > StartupArtwork.project(point).y(), "最低处只有一个角点");
        }
    }

    public static void bothCharacterGridsKeepTheirBoundsAndSamePlainContent() {
        ConsoleIO plain = console(false);
        ConsoleIO colored = console(true);
        for (boolean fine : new boolean[] {false, true}) {
            for (int[] size : new int[][] {{12,6}, {26,16}, {32,20}}) {
                for (double angle : new double[] {0, 45, 90, StartupArtwork.OPEN_ANGLE}) {
                    var frame = StartupArtwork.frame(angle, size[0], size[1], fine);
                    Assertions.equals(size[1], frame.rows(), "各帧行数固定，不留下旧图案");
                    for (int row = 0; row < frame.rows(); row++) {
                        String text = frame.text(row);
                        Assertions.equals(size[0], TerminalText.width(text), "线条始终按显示列宽补齐");
                        Assertions.isFalse(text.contains("\0") || text.contains("\u001b"), "字符画不泄漏内部占位或控制码");
                        Assertions.equals(text, frame.styled(plain, row), "关闭颜色时保留相同字符");
                        Assertions.equals(text, frame.styled(colored, row).replaceAll("\u001b\\[[0-9;]*m", ""),
                                "新颜色只影响着色，不改动形状");
                    }
                }
            }
        }
    }

    private static ConsoleIO console(boolean colored) {
        return new ConsoleIO(new BufferedReader(new StringReader("")),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                TerminalStyle.detect(colored, Map.of(), false), 78);
    }

    private static StartupArtwork.Point difference(StartupArtwork.Point a, StartupArtwork.Point b) {
        return new StartupArtwork.Point(a.x()-b.x(), a.y()-b.y(), a.z()-b.z());
    }

    private static double dot(StartupArtwork.Point a, StartupArtwork.Point b) {
        return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();
    }

    private static double area(StartupArtwork.Point... points) {
        double sum = 0;
        for (int i = 0; i < points.length; i++) {
            var a = StartupArtwork.project(points[i]);
            var b = StartupArtwork.project(points[(i+1)%points.length]);
            sum += a.x()*b.y()-b.x()*a.y();
        }
        return Math.abs(sum)/2;
    }

    private static void near(double expected, double actual, String label) {
        Assertions.isTrue(Math.abs(expected-actual) < 1e-8, label);
    }
}
