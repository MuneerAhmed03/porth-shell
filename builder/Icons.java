import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

class Icons {
    private static void resize(BufferedImage image, Path file, int size) throws Exception {
        var output = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var graphics = output.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        double scale = (double) size / Math.max(image.getWidth(), image.getHeight());
        int w = (int) Math.round(image.getWidth() * scale);
        int h = (int) Math.round(image.getHeight() * scale);
        graphics.drawImage(image, (size - w) / 2, (size - h) / 2, w, h, null);
        graphics.dispose();
        Files.createDirectories(file.getParent());
        ImageIO.write(output, "png", file.toFile());
    }

    public static void main(String[] args) throws Exception {
        Path input = Path.of(args[0]), res = Path.of(args[1]);
        if (Files.exists(input.resolve("icon.png"))) {
            var image = ImageIO.read(input.resolve("icon.png").toFile());
            if (image == null || image.getWidth() != image.getHeight())
                throw new IllegalArgumentException("Expected a square launcher icon");
            String[] densities = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
            int[] sizes = {48, 72, 96, 144, 192};
            for (String name : new String[]{"ic_launcher", "ic_launcher_round"}) {
                Files.deleteIfExists(res.resolve("mipmap-anydpi/" + name + ".xml"));
                for (int i = 0; i < densities.length; i++) {
                    var dir = res.resolve("mipmap-" + densities[i]);
                    Files.deleteIfExists(dir.resolve(name + ".webp"));
                    resize(image, dir.resolve(name + ".png"), sizes[i]);
                }
            }
        }
        if (Files.exists(input.resolve("splash.png"))) {
            var image = ImageIO.read(input.resolve("splash.png").toFile());
            resize(image, res.resolve("drawable-xxxhdpi/porth_splash.png"), 576);
            Files.writeString(res.resolve("drawable/splash_background.xml"), """
                <layer-list xmlns:android="http://schemas.android.com/apk/res/android">
                    <item android:drawable="@color/splash_background" />
                    <item><bitmap android:gravity="center" android:src="@drawable/porth_splash" /></item>
                </layer-list>
                """);
        }
    }
}
