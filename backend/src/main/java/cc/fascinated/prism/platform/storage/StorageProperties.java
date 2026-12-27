package cc.fascinated.prism.platform.storage;

import cc.fascinated.prism.common.security.crypto.SecretMask;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Connection settings for the S3-compatible object store, bound from {@code prism.storage}.
 *
 * @param endpoint  base URL of the S3 API
 * @param region    signing region; most S3-compatible servers accept any value
 * @param bucket    existing bucket every object lives in
 * @param accessKey access key id
 * @param secretKey secret access key
 * @param pathStyle address the bucket in the URL path instead of the host name, which self-hosted servers usually need
 */
@ConfigurationProperties("prism.storage")
public record StorageProperties(String endpoint, String region, String bucket, String accessKey, String secretKey,
	@DefaultValue("false") boolean pathStyle) {

	/**
	 * Hides the secret key, so a logged or printed settings object never exposes it.
	 *
	 * @return the settings with the secret key replaced by a marker
	 */
	@Override
	public String toString() {
		return "StorageProperties[endpoint=" + endpoint + ", region=" + region + ", bucket=" + bucket + ", accessKey="
			+ accessKey + ", secretKey=" + SecretMask.describe(secretKey) + ", pathStyle=" + pathStyle + "]";
	}
}
