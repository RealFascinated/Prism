package cc.fascinated.prism.identity.apikey.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class ApiKeyEndpointTests extends IntegrationTestBase {

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;
	private Account owner;
	private UUID orgId;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		orgId = accounts.createOrg(owner);
		Reply project = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}");
		projectId = UUID.fromString(project.body().get("id").asString());
	}

	private String keysPath() {
		return "/api/v1/projects/" + projectId + "/api-keys";
	}

	private int ingestStatus(String key) throws Exception {
		String body = "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now()
			+ "\",\"events\":[{\"event_name\":\"ping\"}]}";
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
			.header("Content-Type", "application/json").header("Authorization", "Bearer " + key)
			.POST(HttpRequest.BodyPublishers.ofString(body)).build();
		return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
	}

	@Test
	void secretKeyIsReturnedOnceStoredHashedAndUsableForIngest() throws Exception {
		Reply created = owner.client().post(keysPath(), "{\"name\":\"  Backend  \",\"kind\":\"SECRET\"}");
		assertThat(created.status()).isEqualTo(201);
		String key = created.body().get("key").asString();
		assertThat(key).startsWith("prism_sk_").hasSizeGreaterThan(40);
		JsonKey details = new JsonKey(created.body().get("apiKey"));
		assertThat(details.name()).isEqualTo("Backend");
		assertThat(key).startsWith(details.prefix());
		assertThat(details.prefix()).hasSizeLessThan(key.length());

		byte[] storedHash = jdbcTemplate.queryForObject("SELECT key_hash FROM api_keys WHERE id = ?", byte[].class,
			UUID.fromString(details.id()));
		assertThat(Arrays.equals(storedHash, HashUtils.sha256(key))).isTrue();
		assertThat(jdbcTemplate.queryForObject("SELECT key_prefix FROM api_keys WHERE id = ?", String.class,
			UUID.fromString(details.id()))).isEqualTo(details.prefix());

		Reply list = owner.client().get(keysPath());
		assertThat(list.status()).isEqualTo(200);
		assertThat(list.body()).hasSize(1);
		assertThat(list.body().toString()).doesNotContain(key);
		assertThat(list.body().get(0).has("key")).isFalse();
		assertThat(list.body().get(0).get("kind").asString()).isEqualTo("SECRET");
		assertThat(list.body().get(0).get("revokedAt").isNull()).isTrue();
		assertThat(list.body().get(0).get("lastUsedAt").isNull()).isTrue();

		assertThat(ingestStatus(key)).isEqualTo(200);
		assertThat(owner.client().get(keysPath()).body().get(0).get("lastUsedAt").isNull()).isFalse();
	}

	@Test
	void revokedKeyIsRejectedByIngestAndShownAsRevoked() throws Exception {
		Reply created = owner.client().post(keysPath(), "{\"name\":\"k\",\"kind\":\"SECRET\"}");
		String key = created.body().get("key").asString();
		String keyId = created.body().get("apiKey").get("id").asString();
		assertThat(ingestStatus(key)).isEqualTo(200);

		assertThat(owner.client().delete(keysPath() + "/" + keyId).status()).isEqualTo(204);
		assertThat(owner.client().delete(keysPath() + "/" + keyId).status()).isEqualTo(204);
		assertThat(ingestStatus(key)).isEqualTo(401);
		assertThat(owner.client().get(keysPath()).body().get(0).get("revokedAt").isNull()).isFalse();

		Reply unknown = owner.client().delete(keysPath() + "/" + UUID.randomUUID());
		assertThat(unknown.status()).isEqualTo(404);
		assertThat(unknown.body().get("code").asString()).isEqualTo("api_key_not_found");
	}

	@Test
	void publicKeyNeedsOriginsAndSecretKeyForbidsThem() throws Exception {
		Reply publicKey = owner.client().post(keysPath(),
			"{\"name\":\"site\",\"kind\":\"PUBLIC\",\"allowedOrigins\":[\"https://example.com\",\"https://example.com\",\"http://localhost:3000\"]}");
		assertThat(publicKey.status()).isEqualTo(201);
		assertThat(publicKey.body().get("key").asString()).startsWith("prism_pk_");
		assertThat(publicKey.body().get("apiKey").get("allowedOrigins")).hasSize(2);

		for (String body : new String[] {"{\"name\":\"s\",\"kind\":\"PUBLIC\"}",
			"{\"name\":\"s\",\"kind\":\"PUBLIC\",\"allowedOrigins\":[]}",
			"{\"name\":\"s\",\"kind\":\"SECRET\",\"allowedOrigins\":[\"https://example.com\"]}"}) {
			Reply reply = owner.client().post(keysPath(), body);
			assertThat(reply.status()).as(body).isEqualTo(400);
			assertThat(reply.body().get("code").asString()).isEqualTo("invalid_origins");
		}
		for (String body : new String[] {"{\"name\":\"\",\"kind\":\"SECRET\"}", "{\"name\":\"s\"}",
			"{\"name\":\"s\",\"kind\":\"OTHER\"}",
			"{\"name\":\"s\",\"kind\":\"PUBLIC\",\"allowedOrigins\":[\"https://example.com/path\"]}"}) {
			assertThat(owner.client().post(keysPath(), body).status()).as(body).isEqualTo(400);
		}
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM api_keys WHERE project_id = ?", Integer.class,
			projectId)).isEqualTo(1);
	}

	@Test
	void keyManagementNeedsProjectAdmin() throws Exception {
		Account editor = accounts.signUp();
		Account outsider = accounts.signUp();
		accounts.addOrgMember(orgId, editor, "MEMBER");
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, 'EDITOR')",
			projectId, orgId, editor.id());
		String keyId = owner.client().post(keysPath(), "{\"name\":\"k\",\"kind\":\"SECRET\"}").body().get("apiKey")
			.get("id").asString();

		for (Reply reply : new Reply[] {editor.client().get(keysPath()),
			editor.client().post(keysPath(), "{\"name\":\"k\",\"kind\":\"SECRET\"}"),
			editor.client().delete(keysPath() + "/" + keyId)}) {
			assertThat(reply.status()).isEqualTo(403);
			assertThat(reply.body().get("code").asString()).isEqualTo("forbidden");
		}
		for (Reply reply : new Reply[] {outsider.client().get(keysPath()),
			outsider.client().delete(keysPath() + "/" + keyId)}) {
			assertThat(reply.status()).isEqualTo(404);
			assertThat(reply.body().get("code").asString()).isEqualTo("project_not_found");
		}
	}

	@Test
	void archivedProjectBlocksKeyChangesAndIngest() throws Exception {
		String key = owner.client().post(keysPath(), "{\"name\":\"k\",\"kind\":\"SECRET\"}").body().get("key").asString();
		owner.client().post("/api/v1/projects/" + projectId + "/archive", null);
		assertThat(ingestStatus(key)).isEqualTo(403);
		owner.client().post("/api/v1/projects/" + projectId + "/unarchive", null);
		assertThat(ingestStatus(key)).isEqualTo(200);
	}

	@Test
	void stateChangesNeedCsrfToken() throws Exception {
		assertThat(owner.client().post(keysPath(), "{\"name\":\"k\",\"kind\":\"SECRET\"}", false).status())
			.isEqualTo(403);
		assertThat(owner.client().delete(keysPath() + "/" + UUID.randomUUID(), false).status()).isEqualTo(403);
	}

	@Test
	void requestsWithoutSessionAreUnauthorized() throws Exception {
		BrowserClient anonymous = new BrowserClient(port);
		anonymous.get("/api/v1/setup/status");
		assertThat(anonymous.get(keysPath()).status()).isEqualTo(401);
		assertThat(anonymous.post(keysPath(), "{\"name\":\"k\",\"kind\":\"SECRET\"}").status()).isEqualTo(401);
	}

	private record JsonKey(tools.jackson.databind.JsonNode node) {

		String id() {
			return node.get("id").asString();
		}

		String name() {
			return node.get("name").asString();
		}

		String prefix() {
			return node.get("keyPrefix").asString();
		}
	}
}
