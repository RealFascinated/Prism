package cc.fascinated.prism.identity.token.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AccessTokenEndpointTests extends IntegrationTestBase {

	private static final String PATH = "/api/v1/user/access-tokens";

	private Account owner;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
	}

	@Test
	void createReturnsTheTokenOnceAndListNeverExposesIt() throws Exception {
		Reply created = owner.client().post(PATH,
			"{\"name\":\"Claude\",\"scopes\":[\"dashboards:write\"],\"expiresInDays\":90}");
		assertThat(created.status()).isEqualTo(201);
		String token = created.body().get("token").asString();
		assertThat(token).startsWith("prm_");

		Reply list = owner.client().get(PATH);
		assertThat(list.status()).isEqualTo(200);
		assertThat(list.body()).hasSize(1);
		assertThat(list.body().toString()).doesNotContain(token).doesNotContain("tokenHash");
		assertThat(list.body().get(0).has("token")).isFalse();
	}

	@Test
	void deleteRevokesAndOtherUsersCannot() throws Exception {
		String tokenId = owner.client().post(PATH, "{\"name\":\"a\",\"scopes\":[\"dashboards:read\"]}").body()
			.get("accessToken").get("id").asString();
		Account other = accounts().signUp();
		assertThat(other.client().get(PATH).body()).isEmpty();

		Reply foreign = other.client().delete(PATH + "/" + tokenId);
		assertThat(foreign.status()).isEqualTo(404);
		assertThat(foreign.body().get("code").asString()).isEqualTo("token_not_found");

		assertThat(owner.client().delete(PATH + "/" + tokenId).status()).isEqualTo(204);
		assertThat(owner.client().get(PATH).body()).isEmpty();
		assertThat(owner.client().delete(PATH + "/" + tokenId).status()).isEqualTo(404);
	}
}
