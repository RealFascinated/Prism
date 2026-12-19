package cc.fascinated.prism.platform.plugin.controller;

import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.Problems;
import org.junit.jupiter.api.Test;

class PluginUpdateEndpointTests extends IntegrationTestBase {

	private static final String PATH = "/api/v1/plugins/minecraft/update";

	@Test
	void returnsNotFoundWhenNoManifestUrlIsConfigured() throws Exception {
		Problems.assertProblem(anonymous().get(PATH), 404, "plugin_updates_unavailable");
	}
}
