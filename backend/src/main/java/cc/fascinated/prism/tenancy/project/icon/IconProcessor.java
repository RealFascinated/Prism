package cc.fascinated.prism.tenancy.project.icon;

import cc.fascinated.prism.common.exception.ApiException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import com.sksamuel.scrimage.ImmutableImage;
import com.sksamuel.scrimage.webp.WebpWriter;
import net.coobird.thumbnailator.Thumbnails;
import net.coobird.thumbnailator.geometry.Positions;
import org.springframework.http.HttpStatus;

/**
 * Turns an uploaded image into the stored project icon: a 256x256 lossy WebP. The format is decided from the leading bytes
 * (never the declared content type), the pixel size is checked from the header before any pixel is decoded so a
 * small file cannot expand into gigabytes, and the result is re-encoded, which drops all metadata of the original.
 */
public final class IconProcessor {

	public static final int MAX_SOURCE_PIXELS = 4096;
	public static final int ICON_SIZE = 256;
	public static final String CONTENT_TYPE = "image/webp";
	private static final int WEBP_QUALITY = 85;

	private static final WebpWriter WEBP_WRITER = WebpWriter.DEFAULT.withQ(WEBP_QUALITY);
	private static final String UNSUPPORTED = "Upload a PNG, JPEG or WebP image";

	/**
	 * Validates, crops and resizes an uploaded image.
	 *
	 * @param upload the raw uploaded bytes
	 * @param maxUploadBytes the largest accepted upload
	 * @return the WebP bytes to store
	 * @throws ApiException 413 {@code icon_too_large} when the upload exceeds {@code maxUploadBytes}, 400
	 * {@code invalid_icon} when it is not a readable PNG, JPEG or WebP within {@link #MAX_SOURCE_PIXELS} pixels per side
	 */
	public static byte[] toIcon(byte[] upload, long maxUploadBytes) {
		if (upload.length > maxUploadBytes) {
			throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "icon_too_large",
				"The image must be at most " + maxUploadBytes / 1024 + " KB");
		}
		String format = sniffFormat(upload);
		if (format == null) {
			throw invalid(UNSUPPORTED);
		}
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
			ImageReader reader = readerFor(format, input);
			try {
				int width = reader.getWidth(0);
				int height = reader.getHeight(0);
				if (width > MAX_SOURCE_PIXELS || height > MAX_SOURCE_PIXELS) {
					throw invalid("The image must be at most " + MAX_SOURCE_PIXELS + " x " + MAX_SOURCE_PIXELS
						+ " pixels");
				}
				return encode(reader.read(0));
			} finally {
				reader.dispose();
			}
		} catch (IOException | RuntimeException exception) {
			if (exception instanceof ApiException apiException) {
				throw apiException;
			}
			throw invalid("The image could not be read");
		}
	}

	private static ImageReader readerFor(String format, ImageInputStream input) throws IOException {
		Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
		if (input == null || !readers.hasNext()) {
			throw invalid(UNSUPPORTED);
		}
		ImageReader reader = readers.next();
		reader.setInput(input, true, true);
		return reader;
	}

	private static byte[] encode(BufferedImage source) throws IOException {
		int side = Math.min(source.getWidth(), source.getHeight());
		BufferedImage square = Thumbnails.of(source).sourceRegion(Positions.CENTER, side, side)
			.size(ICON_SIZE, ICON_SIZE).imageType(BufferedImage.TYPE_INT_ARGB).asBufferedImage();
		return ImmutableImage.fromAwt(square).bytes(WEBP_WRITER);
	}

	private static String sniffFormat(byte[] bytes) {
		if (startsWith(bytes, 0, 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n')) {
			return "png";
		}
		if (startsWith(bytes, 0, 0xFF, 0xD8, 0xFF)) {
			return "jpeg";
		}
		if (startsWith(bytes, 0, 'R', 'I', 'F', 'F') && startsWith(bytes, 8, 'W', 'E', 'B', 'P')) {
			return "webp";
		}
		return null;
	}

	private static boolean startsWith(byte[] bytes, int offset, int... expected) {
		if (bytes.length < offset + expected.length) {
			return false;
		}
		for (int i = 0; i < expected.length; i++) {
			if ((bytes[offset + i] & 0xFF) != expected[i]) {
				return false;
			}
		}
		return true;
	}

	private static ApiException invalid(String reason) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_icon", reason);
	}
}
