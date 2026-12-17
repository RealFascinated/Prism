package cc.fascinated.prism.tenancy.project.icon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.IconFixtures;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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

	static Stream<Arguments> rasterUploads() {
		return Stream.of(
			Arguments.of("png", IconFixtures.image("png", 640, 480)),
			Arguments.of("jpg", IconFixtures.image("jpg", 640, 480)),
			Arguments.of("webp", IconFixtures.webp()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rasterUploads")
	void convertsRasterFormatsToA256SquareWebp(String format, byte[] upload) throws Exception {
		byte[] icon = IconProcessor.toIcon(upload, MAX_UPLOAD_BYTES);
		BufferedImage decoded = decode(icon);
		assertThat(decoded.getWidth()).isEqualTo(256);
		assertThat(decoded.getHeight()).isEqualTo(256);
		assertThat(icon).startsWith((byte) 'R', (byte) 'I', (byte) 'F', (byte) 'F');
		assertThat(new String(icon, 8, 4, StandardCharsets.US_ASCII)).isEqualTo("WEBP");
	}

	@Test
	void cropsFromTheCentre() throws Exception {
		BufferedImage wide = new BufferedImage(300, 100, BufferedImage.TYPE_INT_RGB);
		for (int x = 0; x < 300; x++) {
			for (int y = 0; y < 100; y++) {
				wide.setRGB(x, y, x < 100 ? 0x00FF00 : x < 200 ? 0xFF0000 : 0x0000FF);
			}
		}
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		ImageIO.write(wide, "png", output);

		BufferedImage decoded = decode(IconProcessor.toIcon(output.toByteArray(), MAX_UPLOAD_BYTES));
		for (int coordinate : new int[] {4, 128, 251}) {
			int rgb = decoded.getRGB(coordinate, coordinate);
			assertThat((rgb >> 16) & 0xFF).isGreaterThan(240);
			assertThat((rgb >> 8) & 0xFF).isLessThan(16);
			assertThat(rgb & 0xFF).isLessThan(16);
		}
	}

	static Stream<byte[]> undecodableUploads() {
		return Stream.of(
			IconFixtures.image("gif", 20, 20),
			"plain text pretending to be a png".getBytes(StandardCharsets.UTF_8),
			new byte[0],
			Arrays.copyOf(IconFixtures.png(100, 100), IconFixtures.png(100, 100).length / 2));
	}

	@ParameterizedTest
	@MethodSource("undecodableUploads")
	void undecodableInputIsInvalidIcon(byte[] upload) {
		assertRejected(upload, 400, "invalid_icon");
	}

	@Test
	void rejectsOversizedPixelDimensionsBeforeDecoding() {
		assertRejected(IconFixtures.png(4097, 16), 400, "invalid_icon");
		assertRejected(IconFixtures.png(16, 4097), 400, "invalid_icon");
	}
}
