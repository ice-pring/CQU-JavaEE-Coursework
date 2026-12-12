package campusloop.ui;

import java.util.Arrays;

/** 将同一个三维纸箱模型绘成细点阵或轻点线；仅依赖 java.base。 */
final class StartupArtwork {
    record Point(double x, double y, double z) { }
    record ScreenPoint(double x, double y) { }

    static final Point BACK = new Point(0, 0, 1);
    static final Point LEFT = new Point(0, 1, 1);
    static final Point RIGHT = new Point(1, 0, 1);
    static final Point FRONT = new Point(1, 1, 1);
    static final Point BOTTOM_LEFT = new Point(0, 1, 0);
    static final Point BOTTOM_RIGHT = new Point(1, 0, 0);
    static final Point BOTTOM = new Point(1, 1, 0);
    static final Point LEFT_EYE = new Point(.31, 1, .52);
    static final Point RIGHT_EYE = new Point(.65, 1, .52);
    static final double OPEN_ANGLE = 115;

    private StartupArtwork() { }

    /** 两片半宽矩形分别铰接在 x=0、x=1 的相对箱边，闭合时自由边恰好相遇。 */
    static Point[][] flaps(double angle) {
        if (!Double.isFinite(angle) || angle < 0 || angle > OPEN_ANGLE) {
            throw new IllegalArgumentException("箱盖角度超出范围");
        }
        double radians = Math.toRadians(angle);
        double half = .5 * Math.cos(radians);
        double lift = .5 * Math.sin(radians);
        return new Point[][] {
            {BACK, LEFT, new Point(half, 1, 1 + lift), new Point(half, 0, 1 + lift)},
            {RIGHT, FRONT, new Point(1 - half, 1, 1 + lift), new Point(1 - half, 0, 1 + lift)}
        };
    }

    static ScreenPoint project(Point point) {
        return new ScreenPoint(215 + 100 * (point.x() - point.y()),
                245 + 56 * (point.x() + point.y()) - 112 * point.z());
    }

    static Frame frame(double angle, int columns, int rows, boolean fine) {
        if (columns < 12 || rows < 6 || columns > 100 || rows > 60) {
            throw new IllegalArgumentException("绘制区域超出范围");
        }
        Point[][] lids = flaps(angle);
        Canvas canvas = new Canvas(columns * (fine ? 2 : 1), rows * (fine ? 4 : 2), fine ? 2 : 1);
        canvas.path(new Point[] {BACK, LEFT, BOTTOM_LEFT, BOTTOM, BOTTOM_RIGHT, RIGHT, BACK}, (byte) 1, 4.2);
        canvas.path(new Point[] {LEFT, FRONT, RIGHT}, (byte) 1, 4.2);
        canvas.path(new Point[] {FRONT, BOTTOM}, (byte) 1, 4.2);
        // 闭合帧同样绘制两片盖板，自由边相遇处就是箱口中央的接缝。
        for (Point[] lid : lids) {
            canvas.erase(lid);
            canvas.path(new Point[] {lid[0], lid[1], lid[2], lid[3], lid[0]}, (byte) 2, 4);
        }
        ScreenPoint leftEye = canvas.local(project(LEFT_EYE));
        ScreenPoint rightEye = canvas.local(project(RIGHT_EYE));
        double radius = Math.min(fine ? 2.2 : 1, Math.abs(rightEye.x() - leftEye.x()) / 3);
        canvas.dottedEye(leftEye, radius);
        canvas.dottedEye(rightEye, radius);
        return canvas.encode(columns, rows, fine);
    }

    static final class Frame {
        private final String[] text;
        private final byte[][] colors;

        private Frame(String[] text, byte[][] colors) {
            this.text = text;
            this.colors = colors;
        }

        int rows() { return text.length; }
        int columns() { return text[0].length(); }
        String text(int row) { return text[row]; }

        String styled(ConsoleIO io, int row) {
            StringBuilder line = new StringBuilder();
            int start = 0;
            while (start < columns()) {
                byte ink = colors[row][start];
                int end = start + 1;
                while (end < columns() && colors[row][end] == ink) { end++; }
                String part = text[row].substring(start, end);
                line.append(ink == 0 ? part : io.illustration(part, ink == 2));
                start = end;
            }
            return line.toString();
        }
    }

    private static final class Canvas {
        private static final int[][] DOTS = {{1, 8}, {2, 16}, {4, 32}, {64, 128}};
        private final byte[][] pixels;
        private final int width;
        private final int height;
        private final double scale;
        private final double offsetX;
        private final double offsetY;
        private final boolean fine;

        Canvas(int width, int height, int density) {
            this.width = width;
            this.height = height;
            fine = density > 1;
            pixels = new byte[height][width];
            scale = Math.min((width - 4 * density) / 250.0, (height - 4 * density) / 310.0);
            offsetX = (width - 250 * scale) / 2 + (fine ? .5 : 0);
            offsetY = (height - 310 * scale) / 2 + (fine ? .5 : 0);
        }

        private ScreenPoint local(ScreenPoint point) {
            return new ScreenPoint(offsetX + (point.x() - 90) * scale,
                    offsetY + (point.y() - 60) * scale);
        }

        void path(Point[] points, byte ink, double weight) {
            for (int index = 0; index < points.length - 1; index++) {
                ScreenPoint a = project(points[index]);
                ScreenPoint b = project(points[index + 1]);
                double length = Math.max(.1, Math.hypot(b.x() - a.x(), b.y() - a.y()));
                double bow = index % 2 == 0 ? -.65 : .65;
                double cx = (a.x() + b.x()) / 2 - (b.y() - a.y()) / length * bow;
                double cy = (a.y() + b.y()) / 2 + (b.x() - a.x()) / length * bow;
                curve(a, new ScreenPoint(cx, cy), b, ink, weight);
            }
        }

        void curve(ScreenPoint a, ScreenPoint control, ScreenPoint b, byte ink, double weight) {
            ScreenPoint previous = a;
            for (int step = 1; step <= 24; step++) {
                double t = step / 24.0;
                ScreenPoint next = new ScreenPoint((1-t)*(1-t)*a.x() + 2*(1-t)*t*control.x() + t*t*b.x(),
                        (1-t)*(1-t)*a.y() + 2*(1-t)*t*control.y() + t*t*b.y());
                line(previous, next, ink, weight);
                previous = next;
            }
        }

        void line(ScreenPoint from, ScreenPoint to, byte ink, double weight) {
            stroke(local(from), local(to), ink, Math.max(.52, weight * scale / 2));
        }

        /** 在同一点阵上等角放置小点，空心、左右一致，不借用圆圈字体。 */
        void dottedEye(ScreenPoint center, double radius) {
            int dots = fine && radius >= 1.5 ? 8 : 4;
            double phase = dots == 8 ? Math.PI / 8 : 0;
            int cx = (int) Math.round(center.x()), cy = (int) Math.round(center.y());
            for (int index = 0; index < dots; index++) {
                double angle = phase + 2 * Math.PI * index / dots;
                int x = cx + (int) Math.round(radius * Math.cos(angle));
                int y = cy + (int) Math.round(radius * Math.sin(angle));
                if (x >= 0 && x < width && y >= 0 && y < height) { pixels[y][x] = 1; }
            }
        }

        private void stroke(ScreenPoint from, ScreenPoint to, byte ink, double radius) {
            if (fine) {
                int steps = Math.max(1, (int) Math.ceil(Math.max(Math.abs(to.x()-from.x()),
                        Math.abs(to.y()-from.y())) * 2));
                for (int step = 0; step <= steps; step++) {
                    double t = step / (double) steps;
                    int x = (int) Math.floor(from.x() + (to.x()-from.x()) * t);
                    int y = (int) Math.floor(from.y() + (to.y()-from.y()) * t);
                    if (x >= 0 && x < width && y >= 0 && y < height) { pixels[y][x] = ink; }
                }
                return;
            }
            int x0 = Math.max(0, (int) Math.floor(Math.min(from.x(), to.x()) - radius));
            int x1 = Math.min(width - 1, (int) Math.ceil(Math.max(from.x(), to.x()) + radius));
            int y0 = Math.max(0, (int) Math.floor(Math.min(from.y(), to.y()) - radius));
            int y1 = Math.min(height - 1, (int) Math.ceil(Math.max(from.y(), to.y()) + radius));
            double dx = to.x() - from.x(), dy = to.y() - from.y();
            double length = dx*dx + dy*dy;
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    double t = length == 0 ? 0 : ((x+.5-from.x())*dx + (y+.5-from.y())*dy) / length;
                    t = Math.max(0, Math.min(1, t));
                    double distanceX = x+.5-from.x()-t*dx;
                    double distanceY = y+.5-from.y()-t*dy;
                    if (distanceX*distanceX + distanceY*distanceY <= radius*radius) { pixels[y][x] = ink; }
                }
            }
        }

        void erase(Point[] polygon) {
            ScreenPoint[] points = Arrays.stream(polygon).map(StartupArtwork::project).map(this::local)
                    .toArray(ScreenPoint[]::new);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    boolean inside = false;
                    for (int i = 0, j = points.length - 1; i < points.length; j = i++) {
                        ScreenPoint a = points[i], b = points[j];
                        if ((a.y() > y+.5) != (b.y() > y+.5)
                                && x+.5 < (b.x()-a.x())*(y+.5-a.y())/(b.y()-a.y()) + a.x()) {
                            inside = !inside;
                        }
                    }
                    if (inside) { pixels[y][x] = 0; }
                }
            }
        }

        Frame encode(int columns, int rows, boolean fine) {
            String[] text = new String[rows];
            byte[][] colors = new byte[rows][columns];
            for (int row = 0; row < rows; row++) {
                StringBuilder line = new StringBuilder();
                for (int column = 0; column < columns; column++) {
                    int mask = 0;
                    byte color = 0;
                    int pixelRows = fine ? 4 : 2;
                    int pixelColumns = fine ? 2 : 1;
                    for (int dy = 0; dy < pixelRows; dy++) {
                        for (int dx = 0; dx < pixelColumns; dx++) {
                            byte pixel = pixels[row * pixelRows + dy][column * pixelColumns + dx];
                            if (pixel != 0) {
                                mask |= fine ? DOTS[dy][dx] : 1 << dy;
                                color = (byte) Math.max(color, pixel);
                            }
                        }
                    }
                    char character = fine ? (mask == 0 ? ' ' : (char) (0x2800 | mask))
                            : switch (mask) { case 1 -> '˙'; case 2 -> '.'; case 3 -> ':'; default -> ' '; };
                    line.append(character);
                    colors[row][column] = color;
                }
                text[row] = line.toString();
            }
            return new Frame(text, colors);
        }
    }
}
