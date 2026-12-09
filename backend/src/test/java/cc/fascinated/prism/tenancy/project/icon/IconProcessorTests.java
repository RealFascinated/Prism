package cc.fascinated.prism.tenancy.project.icon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.IconFixtures;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;

class IconProcessorTests {

	private static final long MAX_UPLOAD_BYTES = DataSize.ofMegabytes(5).toBytes();

	private static BufferedImage decode(byte[] webp) throws Exception {
		return ImageIO.read(new ByteArrayInputStream(webp));
	}

	private static void assertRejected(byte[] upload, int status, String code) {
		assertThatThrownBy(() -> IconProcessor.toIcon(upload, MAX_UPLOAD_BYTES)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> {
				assertThat(exception.getStatus().value()).isEqualTo(status);
				assertThat(exception.getCode()).isEqualTo(code);
			});
	}

	@ParameterizedTest
	@ValueSource(strings = {"png", "jpg"})
	void convertsRasterFormatsToA256SquareWebp(String format) throws Exception {
		byte[] icon = IconProcessor.toIcon(IconFixtures.image(format, 640, 480), MAX_UPLOAD_BYTES);
		BufferedImage decoded = decode(icon);
		assertThat(decoded.getWidth()).isEqualTo(256);
		assertThat(decoded.getHeight()).isEqualTo(256);
		assertThat(icon).startsWith((byte) 'R', (byte) 'I', (byte) 'F', (byte) 'F');
		assertThat(new String(icon, 8, 4, StandardCharsets.US_ASCII)).isEqualTo("WEBP");
	}

	@Test
	void convertsWebp() throws Exception {
		BufferedImage decoded = decode(IconProcessor.toIcon(IconFixtures.webp(), MAX_UPLOAD_BYTES));
		assertThat(decoded.getWidth()).isEqualTo(256);
		assertThat(decoded.getHeight()).isEqualTo(256);
	}

	@Test
	void upscalesSmallImages() throws Exception {
		BufferedImage decoded = decode(IconProcessor.toIcon(IconFixtures.png(32, 32), MAX_UPLOAD_BYTES));
		assertThat(decoded.getWidth()).isEqualTo(256);
	}

	@Test
	void cropsFromTheCentre() throws Exception {
		BufferedImage wide = new BufferedImage(300, 100, BufferedImage.TYPE_INT_RGB);
		for (int x = 0; x < 300; x++) {
			for (int y = 0; y < 100; y++) {
				wide.setRGB(x, y, x < 100 ? 0x00FF00 : x < 200 ? 0xFF0000 : 0x0000FF);
			}
		}
		java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
		ImageIO.write(wide, "png", output);

		BufferedImage decoded = decode(IconProcessor.toIcon(output.toByteArray(), MAX_UPLOAD_BYTES));
		for (int coordinate : new int[] {4, 128, 251}) {
			int rgb = decoded.getRGB(coordinate, coordinate);
			assertThat((rgb >> 16) & 0xFF).isGreaterThan(240);
			assertThat((rgb >> 8) & 0xFF).isLessThan(16);
			assertThat(rgb & 0xFF).isLessThan(16);
		}
	}

	@Test
	void decidesTheFormatFromTheBytesNotTheName() {
		assertRejected("GIF89a not an image".getBytes(StandardCharsets.US_ASCII), 400, "invalid_icon");
		assertRejected(IconFixtures.image("gif", 20, 20), 400, "invalid_icon");
		assertRejected("plain text pretending to be a png".getBytes(StandardCharsets.UTF_8), 400, "invalid_icon");
		assertRejected(new byte[0], 400, "invalid_icon");
	}

	@Test
	void rejectsTruncatedImages() {
		byte[] png = IconFixtures.png(100, 100);
		assertRejected(java.util.Arrays.copyOf(png, png.length / 2), 400, "invalid_icon");
	}

	@Test
	void rejectsOversizedPixelDimensionsBeforeDecoding() {
		assertRejected(IconFixtures.png(4097, 16), 400, "invalid_icon");
		assertRejected(IconFixtures.png(16, 4097), 400, "invalid_icon");
	}

	@Test
	void acceptsTheMaximumPixelDimensions() {
		assertThat(IconProcessor.toIcon(IconFixtures.png(4096, 16), MAX_UPLOAD_BYTES)).isNotEmpty();
	}

	@Test
	void rejectsUploadsOverTheByteLimit() {
		assertRejected(new byte[(int) MAX_UPLOAD_BYTES + 1], 413, "icon_too_large");
	}
}
