package cc.fascinated.prism.support;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;

/**
 * Generates the image uploads used by icon tests. WebP has no writer in the JDK or TwelveMonkeys, so a WebP sample is
 * a checked-in resource instead.
 */
public final class IconFixtures {

	public static byte[] image(String format, int width, int height) {
		BufferedImage image = new BufferedImage(width, height,
			format.equals("jpg") ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		graphics.setColor(Color.RED);
		graphics.fillRect(0, 0, width, height);
		graphics.setColor(Color.BLUE);
		graphics.fillRect(0, 0, width / 2, height / 2);
		graphics.dispose();
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		try {
			ImageIO.write(image, format, output);
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
		return output.toByteArray();
	}

	public static byte[] png(int width, int height) {
		return image("png", width, height);
	}

	public static byte[] jpeg(int width, int height) {
		return image("jpg", width, height);
	}

	public static byte[] webp() {
		try (var stream = IconFixtures.class.getResourceAsStream("/icons/sample.webp")) {
			return stream.readAllBytes();
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}
}
