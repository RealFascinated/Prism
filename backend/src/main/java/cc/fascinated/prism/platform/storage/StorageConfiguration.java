package cc.fascinated.prism.platform.storage;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StorageProperties.class)
public class StorageConfiguration {

	/**
	 * Creates the application-wide S3 client, closed on shutdown. Checksums are only sent and verified when the
	 * operation requires them, because several S3-compatible servers reject the SDK's default trailing checksums.
	 *
	 * @param properties connection settings
	 * @return the shared client
	 */
	@Bean(destroyMethod = "close")
	public S3Client s3Client(StorageProperties properties) {
		return S3Client.builder()
			.endpointOverride(URI.create(properties.endpoint()))
			.region(Region.of(properties.region()))
			.credentialsProvider(StaticCredentialsProvider
				.create(AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
			.forcePathStyle(properties.pathStyle())
			.requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
			.responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
			.build();
	}

	/**
	 * Creates the storage service and checks the bucket as soon as the bean is initialised, so a missing or
	 * unreachable bucket aborts startup instead of failing the first upload.
	 *
	 * @param client     the shared client
	 * @param properties connection settings
	 * @return the storage service
	 */
	@Bean(initMethod = "verifyBucket")
	public ObjectStorage objectStorage(S3Client client, StorageProperties properties) {
		return new ObjectStorage(client, properties.bucket(), properties.endpoint());
	}
}
