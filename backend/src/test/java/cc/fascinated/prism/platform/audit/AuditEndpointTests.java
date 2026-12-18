package cc.fascinated.prism.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class AuditEndpointTests extends IntegrationTestBase {

	@Autowired
	private AuditService auditService;

	private Account owner;
	private UUID orgId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		jdbcTemplate.update("DELETE FROM audit_events");
		owner = accounts().signUp();
		orgId = accounts().createOrg(owner);
	}

	private String path(String query) {
		return "/api/v1/orgs/" + orgId + "/audit-events" + query;
	}

	private List<String> actions(Reply reply) {
		List<String> actions = new ArrayList<>();
		for (JsonNode event : reply.body().get("events")) {
			actions.add(event.get("action").asString());
		}
		return actions;
	}

	@Test
	void keyActionsWriteEventsWithoutSecrets() throws Exception {
		UUID projectId = ProjectFixtures.createProject(owner, orgId, "Web", "web", null);
		Reply key = owner.client().post("/api/v1/projects/" + projectId + "/api-keys",
			"{\"name\":\"Backend\",\"kind\":\"SECRET\"}");
		String secret = key.body().get("key").asString();
		owner.client().delete("/api/v1/projects/" + projectId + "/api-keys/" + key.body().get("apiKey").get("id").asString());

		Reply reply = owner.client().get(path(""));
		assertThat(reply.status()).isEqualTo(200);
		assertThat(actions(reply)).containsExactly("api_key.revoked", "api_key.created", "project.created",
			"org.created");
		JsonNode created = reply.body().get("events").get(1);
		assertThat(created.get("actorEmail").asString()).endsWith("@example.com");
		assertThat(created.get("detail").get("name").asString()).isEqualTo("Backend");
		assertThat(created.get("projectId").asString()).isEqualTo(projectId.toString());
		String stored = jdbcTemplate.queryForObject("SELECT string_agg(detail::text, ' ') FROM audit_events", String.class);
		assertThat(stored).doesNotContain(secret);
	}

	@Test
	void failedAndSuccessfulLoginsAreRecorded() throws Exception {
		String email = jdbcTemplate.queryForObject("SELECT email FROM users WHERE id = ?", String.class, owner.id());
		BrowserClient anonymousClient = anonymous();
		Reply failed = anonymousClient.post("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"wrong-password-1\"}");
		assertThat(failed.status()).isEqualTo(401);
		Integer failures = jdbcTemplate.queryForObject(
			"SELECT count(*) FROM audit_events WHERE action = 'user.login_failed' AND actor_user_id = ?", Integer.class,
			owner.id());
		assertThat(failures).isEqualTo(1);
		Integer logins = jdbcTemplate.queryForObject(
			"SELECT count(*) FROM audit_events WHERE action = 'user.login' AND actor_user_id = ?", Integer.class,
			owner.id());
		assertThat(logins).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT actor_email FROM audit_events WHERE action = 'user.login'",
			String.class)).isEqualTo(email);
	}

	@Test
	void recordKeepsASuppliedEmailAndStoresNoEmailForAMissingActor() {
		UUID missingActor = UUID.randomUUID();
		auditService.record(AuditEvent.of(AuditAction.USER_LOGIN).actor(owner.id(), "supplied@example.com"));
		auditService.record(AuditEvent.of(AuditAction.USER_LOGIN).actor(missingActor));
		assertThat(jdbcTemplate.queryForObject("SELECT actor_email FROM audit_events WHERE actor_user_id = ? "
			+ "AND detail = '{}'::jsonb", String.class, owner.id())).isEqualTo("supplied@example.com");
		assertThat(jdbcTemplate.queryForObject("SELECT actor_email FROM audit_events WHERE actor_user_id = ? "
			+ "AND detail = '{}'::jsonb", String.class, missingActor)).isNull();
	}

	@Test
	void rolledBackChangeLeavesNoEvent() throws Exception {
		Reply duplicate = owner.client().post("/api/v1/orgs",
			"{\"name\":\"Acme\",\"slug\":\"" + jdbcTemplate.queryForObject("SELECT slug FROM orgs WHERE id = ?",
				String.class, orgId) + "\"}");
		assertThat(duplicate.status()).isEqualTo(409);
		Integer created = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'org.created'",
			Integer.class);
		assertThat(created).isEqualTo(1);
	}

	@Test
	void membersAndRoleChangesAreRecordedAndPlainMembersAreRefused() throws Exception {
		Account member = accounts().signUp();
		accounts().addOrgMember(orgId, member, "MEMBER");
		Reply promote = owner.client().patch("/api/v1/orgs/" + orgId + "/members/" + member.id(), "{\"role\":\"ADMIN\"}");
		assertThat(promote.status()).isEqualTo(200);
		Reply events = owner.client().get(path("?action=org."));
		JsonNode changed = events.body().get("events").get(0);
		assertThat(changed.get("action").asString()).isEqualTo("org.member_role_changed");
		assertThat(changed.get("detail").get("role").asString()).isEqualTo("ADMIN");
		assertThat(changed.get("detail").get("previous_role").asString()).isEqualTo("MEMBER");

		Account plain = accounts().signUp();
		accounts().addOrgMember(orgId, plain, "MEMBER");
		assertThat(plain.client().get(path("")).status()).isEqualTo(403);
		assertThat(member.client().get(path("")).status()).isEqualTo(200);
	}

	@Test
	void filtersByActionPrefixProjectActorAndTime() throws Exception {
		UUID projectId = ProjectFixtures.createProject(owner, orgId, "Web", "web", null);
		owner.client().post("/api/v1/projects/" + projectId + "/api-keys", "{\"name\":\"K\",\"kind\":\"SECRET\"}");
		assertThat(actions(owner.client().get(path("?action=api_key.")))).containsExactly("api_key.created");
		assertThat(actions(owner.client().get(path("?project=" + projectId)))).containsExactly("api_key.created",
			"project.created");
		assertThat(actions(owner.client().get(path("?actor=" + UUID.randomUUID())))).isEmpty();
		assertThat(actions(owner.client().get(path("?actor=" + owner.id())))).hasSize(3);
		assertThat(actions(owner.client().get(path("?from=2999-01-01T00:00:00Z")))).isEmpty();
		assertThat(owner.client().get(path("?action=%25")).body().get("events")).isEmpty();
	}

	@Test
	void paginatesWithACursor() throws Exception {
		UUID projectId = ProjectFixtures.createProject(owner, orgId, "Web", "web", null);
		for (int i = 0; i < 4; i++) {
			owner.client().post("/api/v1/projects/" + projectId + "/api-keys", "{\"name\":\"K" + i + "\",\"kind\":\"SECRET\"}");
		}
		List<String> seen = new ArrayList<>();
		String cursor = null;
		int pages = 0;
		do {
			Reply page = owner.client().get(path("?limit=2" + (cursor == null ? "" : "&cursor=" + cursor)));
			assertThat(page.status()).isEqualTo(200);
			for (JsonNode event : page.body().get("events")) {
				seen.add(event.get("id").asString());
			}
			cursor = page.body().get("nextCursor").isNull() ? null : page.body().get("nextCursor").asString();
			pages++;
		} while (cursor != null);
		assertThat(pages).isEqualTo(3);
		assertThat(seen).hasSize(6).doesNotHaveDuplicates();
	}

	@Test
	void purgeDeletesOnlyExpiredEventsAcrossAllBatches() {
		jdbcTemplate.update("INSERT INTO audit_events (created_at, action) "
			+ "SELECT now() - interval '400 days', 'user.old' FROM generate_series(1, 1500)");
		jdbcTemplate.update("INSERT INTO audit_events (created_at, action) VALUES (now() - interval '400 days', 'user.old')");
		jdbcTemplate.update("INSERT INTO audit_events (created_at, action) VALUES (now() - interval '10 days', 'user.old')");
		int deleted = auditService.purgeExpired();
		assertThat(deleted).isEqualTo(1501);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'user.old'",
			Integer.class)).isEqualTo(1);
	}
}
