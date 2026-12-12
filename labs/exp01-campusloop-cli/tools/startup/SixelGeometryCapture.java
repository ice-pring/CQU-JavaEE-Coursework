package campusloop.ui;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Build-only image study: export the production model, not a second approximation. */
public final class SixelGeometryCapture {
    private SixelGeometryCapture() { }

    public static void main(String[] args) throws Exception {
        StringBuilder json = new StringBuilder("[");
        for (int step = 0; step <= 20; step++) {
            if (step > 0) { json.append(','); }
            double progress = step / 20.0;
            double angle = StartupArtwork.OPEN_ANGLE * (1 - Math.pow(1 - progress, 3));
            json.append("{\"angle\":").append(angle).append(",\"body\":[");
            appendPoints(json, new StartupArtwork.Point[] {StartupArtwork.BACK, StartupArtwork.LEFT,
                    StartupArtwork.BOTTOM_LEFT, StartupArtwork.BOTTOM, StartupArtwork.BOTTOM_RIGHT,
                    StartupArtwork.RIGHT, StartupArtwork.BACK});
            json.append(',');
            appendPoints(json, new StartupArtwork.Point[] {StartupArtwork.LEFT, StartupArtwork.FRONT,
                    StartupArtwork.RIGHT});
            json.append(',');
            appendPoints(json, new StartupArtwork.Point[] {StartupArtwork.FRONT, StartupArtwork.BOTTOM});
            json.append("],\"lids\":[");
            var lids = StartupArtwork.flaps(angle);
            appendPoints(json, lids[0]);
            json.append(',');
            appendPoints(json, lids[1]);
            json.append("],\"eyes\":");
            appendPoints(json, new StartupArtwork.Point[] {StartupArtwork.LEFT_EYE, StartupArtwork.RIGHT_EYE});
            json.append('}');
        }
        Files.writeString(Path.of(args[0]), json.append(']').toString(), StandardCharsets.UTF_8);
    }

    private static void appendPoints(StringBuilder json, StartupArtwork.Point[] points) {
        json.append('[');
        for (int index = 0; index < points.length; index++) {
            if (index > 0) { json.append(','); }
            var point = StartupArtwork.project(points[index]);
            json.append(String.format(Locale.ROOT, "[%.7f,%.7f]", point.x(), point.y()));
        }
        json.append(']');
    }
}
