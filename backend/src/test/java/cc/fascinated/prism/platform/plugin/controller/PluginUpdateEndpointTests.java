package cc.fascinated.prism.platform.plugin.controller;

import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.Problems;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Runs with the S3 URL blank, which needs its own Spring context: the shared test context uses the default S3 URL.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "prism.plugins.s3-url=")
class PluginUpdateEndpointTests extends IntegrationTestBase {

	private static final String PATH = "/api/v1/plugins/minecraft/update";

	@Test
	void returnsNotFoundWhenNoS3UrlIsConfigured() throws Exception {
		Problems.assertProblem(anonymous().get(PATH), 404, "plugin_updates_unavailable");
	}
}
