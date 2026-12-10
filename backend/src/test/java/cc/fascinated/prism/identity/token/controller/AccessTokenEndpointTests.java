package cc.fascinated.prism.identity.token.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccessTokenEndpointTests extends IntegrationTestBase {

	private static final String PATH = "/api/v1/user/access-tokens";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;
	private Account owner;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
	}

	@Test
	void createReturnsTheTokenOnceAndListNeverExposesIt() throws Exception {
		Reply created = owner.client().post(PATH,
			"{\"name\":\"Claude\",\"scopes\":[\"dashboards:write\"],\"expiresInDays\":90}");
		assertThat(created.status()).isEqualTo(201);
		String token = created.body().get("token").asString();
		assertThat(token).startsWith("prm_");
		assertThat(created.body().get("accessToken").get("scopes").get(0).asString()).isEqualTo("dashboards:write");
		assertThat(created.body().get("accessToken").get("expiresAt").isNull()).isFalse();

		Reply list = owner.client().get(PATH);
		assertThat(list.status()).isEqualTo(200);
		assertThat(list.body()).hasSize(1);
		assertThat(list.body().toString()).doesNotContain(token).doesNotContain("tokenHash");
		assertThat(list.body().get(0).has("token")).isFalse();
		assertThat(list.body().get(0).get("name").asString()).isEqualTo("Claude");
		assertThat(list.body().get(0).get("lastUsedAt").isNull()).isTrue();
	}

	@Test
	void listOnlyShowsTheCallersTokens() throws Exception {
		owner.client().post(PATH, "{\"name\":\"mine\",\"scopes\":[\"dashboards:read\"]}");
		Account other = accounts.signUp();

		assertThat(other.client().get(PATH).body()).isEmpty();
	}

	@Test
	void validationAndConflictsUseStableCodes() throws Exception {
		assertThat(owner.client().post(PATH, "{\"name\":\"\",\"scopes\":[\"dashboards:read\"]}").status()).isEqualTo(400);
		assertThat(owner.client().post(PATH, "{\"name\":\"a\",\"scopes\":[]}").status()).isEqualTo(400);
		assertThat(owner.client().post(PATH, "{\"name\":\"a\",\"scopes\":[\"nope\"]}").status()).isEqualTo(400);
		Reply badExpiry = owner.client().post(PATH,
			"{\"name\":\"a\",\"scopes\":[\"dashboards:read\"],\"expiresInDays\":7}");
		assertThat(badExpiry.status()).isEqualTo(400);

		assertThat(owner.client().post(PATH, "{\"name\":\"a\",\"scopes\":[\"dashboards:read\"]}").status()).isEqualTo(201);
		Reply duplicate = owner.client().post(PATH, "{\"name\":\"a\",\"scopes\":[\"dashboards:read\"]}");
		assertThat(duplicate.status()).isEqualTo(409);
		assertThat(duplicate.body().get("code").asString()).isEqualTo("name_taken");

		Reply unknownProject = owner.client().post(PATH,
			"{\"name\":\"b\",\"scopes\":[\"dashboards:read\"],\"projectIds\":[\"" + UUID.randomUUID() + "\"]}");
		assertThat(unknownProject.status()).isEqualTo(404);
		assertThat(unknownProject.body().get("code").asString()).isEqualTo("project_not_found");
	}

	@Test
	void requiresASessionAndCsrfHeader() throws Exception {
		BrowserClient anonymous = new BrowserClient(port);
		anonymous.get("/api/v1/setup/status");
		assertThat(anonymous.get(PATH).status()).isEqualTo(401);
		assertThat(anonymous.post(PATH, "{\"name\":\"a\",\"scopes\":[\"dashboards:read\"]}").status()).isIn(401, 403);

		Reply noCsrf = owner.client().post(PATH, "{\"name\":\"a\",\"scopes\":[\"dashboards:read\"]}", false);
		assertThat(noCsrf.status()).isEqualTo(403);
		assertThat(owner.client().delete(PATH + "/" + UUID.randomUUID(), false).status()).isEqualTo(403);
	}

	@Test
	void deleteRevokesAndOtherUsersCannot() throws Exception {
		String tokenId = owner.client().post(PATH, "{\"name\":\"a\",\"scopes\":[\"dashboards:read\"]}").body()
			.get("accessToken").get("id").asString();
		Account other = accounts.signUp();

		Reply foreign = other.client().delete(PATH + "/" + tokenId);
		assertThat(foreign.status()).isEqualTo(404);
		assertThat(foreign.body().get("code").asString()).isEqualTo("token_not_found");

		assertThat(owner.client().delete(PATH + "/" + tokenId).status()).isEqualTo(204);
		assertThat(owner.client().get(PATH).body()).isEmpty();
		assertThat(owner.client().delete(PATH + "/" + tokenId).status()).isEqualTo(404);
	}
}
