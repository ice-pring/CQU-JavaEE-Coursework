package campusloop.ui;

import java.util.ArrayList;
import java.util.List;

/** 中文终端的保守列宽计算与折行；不依赖字体、光标控制或第三方库。 */
public final class TerminalText {

    private TerminalText() {
    }

    /** 展示用户文本时移除终端控制字符，避免商品文本被当成样式或光标指令。 */
    public static String clean(String text) {
        StringBuilder safe = new StringBuilder();
        text.replace("\r\n", "\n").replace('\r', '\n').codePoints().forEach(codePoint -> {
            if (codePoint == '\n') {
                safe.append('\n');
            } else if (codePoint == '\t') {
                safe.append(' ');
            } else if (!Character.isISOControl(codePoint)) {
                safe.appendCodePoint(codePoint);
            }
        });
        return safe.toString();
    }

    public static int width(String text) {
        return clean(text).codePoints().map(TerminalText::columns).sum();
    }

    public static List<String> wrap(String text, int maxColumns) {
        if (maxColumns < 2) {
            throw new IllegalArgumentException("折行宽度至少为2列");
        }
        List<String> lines = new ArrayList<>();
        for (String paragraph : clean(text).split("\n", -1)) {
            int start = 0;
            int offset = 0;
            int used = 0;
            while (offset < paragraph.length()) {
                int codePoint = paragraph.codePointAt(offset);
                int nextWidth = columns(codePoint);
                if (used + nextWidth > maxColumns && offset > start) {
                    lines.add(paragraph.substring(start, offset));
                    start = offset;
                    used = 0;
                }
                used += nextWidth;
                offset += Character.charCount(codePoint);
            }
            lines.add(paragraph.substring(start));
        }
        return List.copyOf(lines);
    }

    private static int columns(int codePoint) {
        int type = Character.getType(codePoint);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK) {
            return 0;
        }
        // 汉字、全角标点及常见东亚字符占两列；不用emoji构成界面或依赖复杂字形对齐。
        boolean wide = (codePoint >= 0x1100 && codePoint <= 0x115f)
                || (codePoint >= 0x2e80 && codePoint <= 0xa4cf)
                || (codePoint >= 0xac00 && codePoint <= 0xd7a3)
                || (codePoint >= 0xf900 && codePoint <= 0xfaff)
                || (codePoint >= 0xfe10 && codePoint <= 0xfe6f)
                || (codePoint >= 0xff01 && codePoint <= 0xff60)
                || (codePoint >= 0xffe0 && codePoint <= 0xffe6)
                || (codePoint >= 0x1f300 && codePoint <= 0x1faff)
                || (codePoint >= 0x20000 && codePoint <= 0x3fffd);
        return wide ? 2 : 1;
    }
}
