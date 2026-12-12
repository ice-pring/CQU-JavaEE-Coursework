package campusloop.ui;

import campusloop.test.Assertions;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 图片能力、资源故障和实际像素尺寸到文本列宽的边界检查。 */
public final class SixelStartupTest {
    private SixelStartupTest() { }

    public static void graphicsRequiresVerifiedCapabilityAndPixelDimensions() {
        Assertions.isTrue(SixelStartup.cells(Map.of()).isEmpty(), "未知终端不能发送图片控制码");
        Assertions.isTrue(SixelStartup.cells(Map.of("CAMPUSLOOP_SIXEL", "1")).isEmpty(), "不能猜测像素单元尺寸");
        for (String value : new String[] {"-1", "0", "3", "101", "invalid"}) {
            Assertions.isTrue(SixelStartup.cells(Map.of("CAMPUSLOOP_SIXEL", "1",
                    "CAMPUSLOOP_CELL_WIDTH", value, "CAMPUSLOOP_CELL_HEIGHT", "16")).isEmpty(),
                    "拒绝异常单元宽度，改用文字界面");
        }
        var cell = SixelStartup.cells(Map.of("CAMPUSLOOP_SIXEL", "1",
                "CAMPUSLOOP_CELL_WIDTH", "8", "CAMPUSLOOP_CELL_HEIGHT", "16")).orElseThrow();
        Assertions.equals(8, cell.width(), "保留终端实测宽度");
        Assertions.equals(16, cell.height(), "保留终端实测高度");
    }

    public static void resourcesAreCompleteAndFailuresFallBackBeforeRendering() {
        var frames = SixelStartup.readFrames(SixelStartupTest.class::getResourceAsStream).orElseThrow();
        Assertions.equals(21, frames.size(), "完整的闭合到展开资源随源码构建复制");
        Assertions.isFalse(frames.get(0).equals(frames.get(20)), "资源包含不同姿态");
        Assertions.isTrue(SixelStartup.readFrames(name -> null).isEmpty(), "丢失资源应安全退回字符图案");
        byte[] corrupt = "\u001b[2J".getBytes(StandardCharsets.US_ASCII);
        Assertions.isTrue(SixelStartup.readFrames(name -> new ByteArrayInputStream(corrupt)).isEmpty(),
                "不把异常资源当作显示指令输出");
        Assertions.isTrue(SixelStartup.readFrames(name -> new InputStream() {
            @Override public int read() throws IOException { throw new IOException("controlled read failure"); }
        }).isEmpty(), "资源IO失败不影响进入菜单");
    }

    public static void imageSpaceAndNativeLabelsRespectActualCellSize() {
        var cell = new SixelStartup.CellSize(8, 16);
        var wide = SixelStartup.layout(cell, 78, 30).orElseThrow();
        Assertions.equals(17, wide.rows(), "258像素不能截断成16行");
        Assertions.isTrue(wide.wide(), "宽终端把标题放在图案右侧");
        Assertions.isTrue(wide.labelColumn() * cell.width() >= 3 * cell.width() + SixelStartup.WIDTH,
                "文字不覆盖图片的右边缘");
        Assertions.isFalse(SixelStartup.layout(cell, 32, 30).orElseThrow().wide(), "窄终端把标题排在下方");
        Assertions.isTrue(SixelStartup.layout(cell, 31, 30).isEmpty(), "图片宽度放不下时改用字符画");
        Assertions.isTrue(SixelStartup.layout(cell, 78, 20).isEmpty(), "图片高度放不下时改用字符画");
        var tallerCell = SixelStartup.layout(new SixelStartup.CellSize(12, 24), 78, 30).orElseThrow();
        Assertions.equals(11, tallerCell.rows(), "大字号按实际高度预留空间，避免过多空白");
    }
}
