import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Comparator;

import javax.imageio.ImageIO;

public class Icons {
    static final double X = 54, Y = 55.5, RING = 26.62;

    static Shape circle(double radius) {
        return new Ellipse2D.Double(X - radius, Y - radius, 2 * radius, 2 * radius);
    }

    static Shape light(double fromX, double fromY, double toX, double toY) {
        double start = Math.toDegrees(Math.atan2(Y - fromY, fromX - X)), end = Math.toDegrees(Math.atan2(Y - toY, toX - X));
        return new Arc2D.Double(X - RING, Y - RING, 2 * RING, 2 * RING, start, Math.IEEEremainder(end - start, 360), Arc2D.OPEN);
    }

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

    static byte[] png(int size) throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(tile(size), "png", bytes);
        return bytes.toByteArray();
    }

    static void ico(Path file, int... sizes) throws Exception {
        var images = new byte[sizes.length][];
        for (int i = 0; i < sizes.length; i++) images[i] = png(sizes[i]);
        int offset = 6 + 16 * sizes.length;
        var out = ByteBuffer.allocate(offset + Arrays.stream(images).mapToInt(it -> it.length).sum()).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        for (int i = 0; i < sizes.length; i++) {
            out.put((byte) sizes[i]).put((byte) sizes[i]).put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32).putInt(images[i].length).putInt(offset);
            offset += images[i].length;
        }
        for (var image : images) out.put(image);
        Files.write(file, out.array());
    }

    public static void main(String[] args) throws Exception {
        var set = Files.createTempDirectory("glyphkit").resolve("glyphkit.iconset");
        Files.createDirectory(set);
        for (int n : new int[]{16, 32, 128, 256, 512}) {
            ImageIO.write(tile(n), "png", set.resolve("icon_" + n + "x" + n + ".png").toFile());
            ImageIO.write(tile(n * 2), "png", set.resolve("icon_" + n + "x" + n + "@2x.png").toFile());
        }
        var made = new ProcessBuilder("iconutil", "-c", "icns", "-o", "desktopApp/icons/glyphkit.icns", set.toString()).inheritIO().start().waitFor();
        if (made != 0) throw new IllegalStateException("iconutil failed");
        try (var files = Files.walk(set.getParent())) {
            for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
        ico(Path.of("desktopApp/icons/glyphkit.ico"), 16, 24, 32, 48, 64, 256);
        ImageIO.write(tile(512), "png", Path.of("desktopApp/src/main/composeResources/drawable/icon.png").toFile());
        ImageIO.write(tile(256), "png", Path.of("docs/images/icon.png").toFile());
    }
}
