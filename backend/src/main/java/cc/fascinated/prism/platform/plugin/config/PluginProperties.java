package cc.fascinated.prism.platform.plugin.config;

import java.net.URI;
import java.util.Arrays;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Plugin distribution settings, bound from {@code prism.plugins}. The update endpoint builds the manifest and signature
 * URLs as {@code <s3-url>/<bucket>/<path>/}, so the three values together name where plugin builds are published. A blank
 * S3 URL turns updates off. Startup fails on an invalid value, so a broken address never reaches the download buttons.
 *
 * @param s3Url base https URL of the S3 endpoint without a trailing slash, or {@code null} when updates are off
 * @param bucket bucket holding the plugin builds
 * @param minecraft where the Minecraft builds live inside the bucket
 */
@ConfigurationProperties("prism.plugins")
public record PluginProperties(String s3Url, String bucket, Minecraft minecraft) {

	public PluginProperties {
		s3Url = normalizeS3Url(s3Url);
		bucket = normalizeKeyPart(bucket, "prism.plugins.bucket");
		minecraft = minecraft == null ? new Minecraft(null) : minecraft;
		if (s3Url != null) {
			requireKeyPart(bucket, "prism.plugins.bucket");
			requireKeyPart(minecraft.path(), "prism.plugins.minecraft.path");
		}
	}

	public record Minecraft(String path) {

		public Minecraft {
			path = normalizeKeyPart(path, "prism.plugins.minecraft.path");
		}
	}

	/**
	 * Strips whitespace and trailing slashes from the S3 URL and checks that it is an absolute https URL with a host.
	 *
	 * @param value the configured S3 URL, may be blank
	 * @return the normalized URL, or {@code null} when blank
	 * @throws IllegalArgumentException when the value is not an absolute https URL with a host
	 */
	private static String normalizeS3Url(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String normalized = value.strip().replaceAll("/+$", "");
		try {
			URI uri = URI.create(normalized);
			if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawQuery() == null && uri.getRawFragment() == null) {
				return normalized;
			}
		} catch (IllegalArgumentException exception) {
			throw new IllegalArgumentException("prism.plugins.s3-url must be an absolute https URL", exception);
		}
		throw new IllegalArgumentException("prism.plugins.s3-url must be an absolute https URL");
	}

	/**
	 * Strips leading and trailing slashes from a bucket or key folder and rejects empty segments and dot segments, which
	 * would let a URL climb out of the bucket.
	 *
	 * @param value the configured value, may be blank
	 * @param propertyName the property name used in the error message
	 * @return the normalized value, or {@code null} when blank
	 * @throws IllegalArgumentException when the value contains an empty, {@code .} or {@code ..} segment
	 */
	private static String normalizeKeyPart(String value, String propertyName) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String normalized = value.strip().replaceAll("^/+|/+$", "");
		boolean hasBadSegment = Arrays.stream(normalized.split("/", -1))
			.anyMatch((segment) -> segment.isEmpty() || segment.equals(".") || segment.equals(".."));
		if (hasBadSegment) {
			throw new IllegalArgumentException(propertyName + " must not contain empty, '.' or '..' segments");
		}
		return normalized;
	}

	/**
	 * Fails startup when a value needed to build update URLs is missing.
	 *
	 * @param value the normalized value, may be {@code null}
	 * @param propertyName the property name used in the error message
	 * @throws IllegalArgumentException when the value is {@code null}
	 */
	private static void requireKeyPart(String value, String propertyName) {
		if (value == null) {
			throw new IllegalArgumentException(propertyName + " is required when prism.plugins.s3-url is set");
		}
	}
}
