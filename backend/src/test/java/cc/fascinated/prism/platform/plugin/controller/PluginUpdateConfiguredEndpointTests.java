package cc.fascinated.prism.platform.plugin.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Runs with the manifest URL set, which needs its own Spring context: the shared test context leaves it unset.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
	properties = "prism.plugins.manifest-url=https://plugins.example.test/minecraft/manifest.json")
class PluginUpdateConfiguredEndpointTests extends IntegrationTestBase {

	private static final String PATH = "/api/v1/plugins/minecraft/update";

	@Test
	void returnsTheConfiguredManifestUrlToAnonymousCaller() throws Exception {
		BrowserClient.Reply reply = anonymous().get(PATH);

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("manifestUrl").asString())
			.isEqualTo("https://plugins.example.test/minecraft/manifest.json");
	}
}
