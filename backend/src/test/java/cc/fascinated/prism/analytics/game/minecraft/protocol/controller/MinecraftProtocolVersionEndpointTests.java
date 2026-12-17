package cc.fascinated.prism.analytics.game.minecraft.protocol.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MinecraftProtocolVersionEndpointTests extends IntegrationTestBase {

	private static final String PATH = "/api/v1/minecraft/protocol-versions";

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	@Test
	void listsNamedVersionsNewestFirstWithRangeAndExactLabels() throws Exception {
		Account user = accounts().signUp();

		Reply listed = user.client().get(PATH);

		assertThat(listed.status()).isEqualTo(200);
		assertThat(listed.body().size()).isGreaterThan(1);
		assertThat(listed.body().get(0).get("protocol").asInt()).isEqualTo(778);
		assertThat(listed.body().get(0).get("label").asString()).isEqualTo("26.4");
		assertThat(labelOf(listed.body(), 767)).isEqualTo("1.21 & 1.21.1");
		assertThat(labelOf(listed.body(), 774)).isEqualTo("1.21.11");
		for (int index = 1; index < listed.body().size(); index++) {
			assertThat(listed.body().get(index - 1).get("protocol").asInt())
				.isGreaterThan(listed.body().get(index).get("protocol").asInt());
		}
	}

	@Test
	void rejectsAnonymousCaller() throws Exception {
		assertThat(anonymous().get(PATH).status()).isEqualTo(401);
	}

	private static String labelOf(tools.jackson.databind.JsonNode versions, int protocol) {
		for (tools.jackson.databind.JsonNode version : versions) {
			if (version.get("protocol").asInt() == protocol) {
				return version.get("label").asString();
			}
		}
		throw new AssertionError("no version for protocol " + protocol);
	}
}
