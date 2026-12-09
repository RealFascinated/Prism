package cc.fascinated.prism.platform.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.s3.S3Client;

class ObjectStorageTests extends IntegrationTestBase {

	@Autowired
	private S3Client client;
	@Autowired
	private ObjectStorage objectStorage;

	@Test
	void storesReadsAndDeletesObjectsIdempotently() {
		objectStorage.put("tests/a.bin", new byte[] {1, 2, 3}, "application/octet-stream");
		StoredObject stored = objectStorage.get("tests/a.bin").orElseThrow();
		assertThat(stored.content()).containsExactly(1, 2, 3);
		assertThat(stored.contentType()).isEqualTo("application/octet-stream");

		objectStorage.delete("tests/a.bin");
		objectStorage.delete("tests/a.bin");
		assertThat(objectStorage.get("tests/a.bin")).isEmpty();
	}

	@Test
	void verifiesTheBucketAndNeverCreatesIt() {
		assertThatCode(objectStorage::verifyBucket).doesNotThrowAnyException();
		ObjectStorage missing = new ObjectStorage(client, "no-such-bucket", "http://s3.example");
		assertThatThrownBy(missing::verifyBucket).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("no-such-bucket").hasMessageContaining("does not exist");
	}
}
