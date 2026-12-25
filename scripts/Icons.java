import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.Comparator;
import javax.imageio.ImageIO;

/**
 * Draws the Mac window's icon and the README's from the same shapes as the phone app's ic_launcher_foreground.xml:
 *
 *     java scripts/Icons.java
 *
 * Needs a Mac, whose iconutil makes the .icns file. The menu bar uses the phone app's ic_glyph.xml as it is.
 */
public class Icons {
    // On the phone icon's grid of 108, of which the middle 72 show.
    static final double X = 54, Y = 55.5, RING = 26.62;

    static Shape circle(double radius) { return new Ellipse2D.Double(X - radius, Y - radius, 2 * radius, 2 * radius); }

    /** The light on the ring from one point to another. */
    static Shape light(double fromX, double fromY, double toX, double toY) {
        double start = Math.toDegrees(Math.atan2(Y - fromY, fromX - X)), end = Math.toDegrees(Math.atan2(Y - toY, toX - X));
        return new Arc2D.Double(X - RING, Y - RING, 2 * RING, 2 * RING, start, Math.IEEEremainder(end - start, 360), Arc2D.OPEN);
    }

    /** A rounded square with the margin that macOS expects. */
    static BufferedImage tile(int size) {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 1024.0, size / 1024.0);
        g.setColor(Color.BLACK);
        g.fill(new RoundRectangle2D.Double(100, 100, 824, 824, 370, 370));
        g.translate(512, 512);
        g.scale(824 / 72.0, 824 / 72.0);
        g.translate(-54, -54);
        g.setColor(new Color(0x242426));
        g.fill(circle(20.5));
        g.setColor(new Color(0xD71921));
        g.fill(circle(5));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(light(28.53, 47.76, 41.95, 31.76));
        g.draw(new Line2D.Double(80.62, 46.16, 80.62, 64.84));
        g.draw(light(29.81, 66.63, 35.51, 74.65));
        g.dispose();
        return image;
    }

    public static void main(String[] args) throws Exception {
        var set = Files.createTempDirectory("glyphkit").resolve("glyphkit.iconset");
        Files.createDirectory(set);
        for (int n : new int[] {16, 32, 128, 256, 512}) {
            ImageIO.write(tile(n), "png", set.resolve("icon_" + n + "x" + n + ".png").toFile());
            ImageIO.write(tile(n * 2), "png", set.resolve("icon_" + n + "x" + n + "@2x.png").toFile());
        }
        var made = new ProcessBuilder("iconutil", "-c", "icns", "-o", "desktopApp/icons/glyphkit.icns", set.toString()).inheritIO().start().waitFor();
        if (made != 0) throw new IllegalStateException("iconutil failed");
        try (var files = Files.walk(set.getParent())) {
            for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
        ImageIO.write(tile(512), "png", Path.of("desktopApp/src/main/resources/icon.png").toFile());
        ImageIO.write(tile(256), "png", Path.of("docs/images/icon.png").toFile());
    }
}
