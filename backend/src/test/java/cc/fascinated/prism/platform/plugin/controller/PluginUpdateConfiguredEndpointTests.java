package cc.fascinated.prism.platform.plugin.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Runs with its own S3 URL, bucket and path, which needs its own Spring context: the shared test context uses the defaults.
 * The path carries slashes on purpose, to cover normalization.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
	"prism.plugins.s3-url=https://plugins.example.test/",
	"prism.plugins.bucket=updates",
	"prism.plugins.minecraft.path=/paper/"
})
class PluginUpdateConfiguredEndpointTests extends IntegrationTestBase {

	private static final String PATH = "/api/v1/plugins/minecraft/update";

	@Test
	void returnsFullManifestAndSignatureUrlsToAnonymousCaller() throws Exception {
		BrowserClient.Reply reply = anonymous().get(PATH);

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("manifestUrl").asString())
			.isEqualTo("https://plugins.example.test/updates/paper/manifest.json");
		assertThat(reply.body().get("signatureUrl").asString())
			.isEqualTo("https://plugins.example.test/updates/paper/manifest.json.sig");
	}
}
