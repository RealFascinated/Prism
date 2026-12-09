package cc.fascinated.prism.platform.storage;

import java.util.Optional;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * Stores small objects in the one configured bucket. The bucket must already exist: it is never created here, so a
 * wrong bucket name or endpoint fails startup rather than silently writing somewhere unexpected. Failures of the
 * store surface as unchecked SDK exceptions.
 */
public class ObjectStorage {

	private final S3Client client;
	private final String bucket;
	private final String endpoint;

	public ObjectStorage(S3Client client, String bucket, String endpoint) {
		this.client = client;
		this.bucket = bucket;
		this.endpoint = endpoint;
	}

	/**
	 * Checks that the bucket exists and is reachable with the configured credentials.
	 *
	 * @throws IllegalStateException with a readable reason when it is not
	 */
	public void verifyBucket() {
		try {
			client.headBucket((request) -> request.bucket(bucket));
		} catch (S3Exception exception) {
			String reason = exception.statusCode() == 404 ? "the bucket does not exist"
				: "the server answered " + exception.statusCode() + " (check the access key, secret key and bucket)";
			throw new IllegalStateException("Object storage bucket '" + bucket + "' at " + endpoint + " is unusable: "
				+ reason + ". Create the bucket first; the application does not create it.", exception);
		} catch (SdkException exception) {
			throw new IllegalStateException("Object storage at " + endpoint + " is unreachable: "
				+ exception.getMessage() + ". Check S3_ENDPOINT and that the server is running.", exception);
		}
	}

	/**
	 * Writes an object, replacing any existing one under the same key.
	 *
	 * @param key         the object key
	 * @param content     the bytes to store
	 * @param contentType the media type stored with the object
	 */
	public void put(String key, byte[] content, String contentType) {
		client.putObject((request) -> request.bucket(bucket).key(key).contentType(contentType),
			RequestBody.fromBytes(content));
	}

	/**
	 * Reads an object.
	 *
	 * @param key the object key
	 * @return the object, or empty when the key does not exist
	 */
	public Optional<StoredObject> get(String key) {
		try {
			ResponseBytes<GetObjectResponse> response = client
				.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build());
			return Optional.of(new StoredObject(response.asByteArray(), response.response().contentType()));
		} catch (NoSuchKeyException exception) {
			return Optional.empty();
		}
	}

	/**
	 * Removes an object. Removing a key that does not exist succeeds, so it is safe to repeat.
	 *
	 * @param key the object key
	 */
	public void delete(String key) {
		client.deleteObject((request) -> request.bucket(bucket).key(key));
	}
}
