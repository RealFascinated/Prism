package cc.fascinated.prism.analytics.game.minecraft.vote.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MinecraftVoteSiteEndpointTests extends IntegrationTestBase {

	private static final String SERVER = "018f3c2a-7b8c-7d4e-9f10-0123456789ab";

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private record Tenant(Account owner, UUID orgId, UUID projectId) {
	}

	private Tenant project(String slug, String type) throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		String typeField = type == null ? "" : ",\"type\":\"" + type + "\"";
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"" + slug + "\"" + typeField + "}");
		assertThat(created.status()).isEqualTo(201);
		return new Tenant(owner, orgId, UUID.fromString(created.body().get("id").asString()));
	}

	/**
	 * Registers a server of the tenant's project, so it can be chosen as a vote site's reporter.
	 */
	private void registerServer(Tenant tenant, String serverId) throws Exception {
		String key = ProjectFixtures.secretKey(jdbcTemplate, tenant.projectId());
		Reply registered = new BrowserClient(port).withHeader("Authorization", "Bearer " + key)
			.put("/api/v1/servers/" + serverId + "/registration", "{\"name\":\"lobby\",\"software\":\"paper\","
				+ "\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}");
		assertThat(registered.status()).isEqualTo(200);
	}

	private static String base(Tenant tenant) {
		return "/api/v1/projects/" + tenant.projectId() + "/minecraft/vote-sites";
	}

	private static Reply create(Tenant tenant, String site, String reporterId) throws Exception {
		return tenant.owner().client().post(base(tenant), "{\"site\":\"" + site + "\",\"name\":\"Main list\","
			+ "\"reporter_id\":\"" + reporterId + "\",\"enabled\":true}");
	}

	@Test
	void siteCrudFollowsRevisionsAndConflicts() throws Exception {
		Tenant tenant = project("votes", "minecraft");
		registerServer(tenant, SERVER);

		Reply created = create(tenant, "example-vote-list", SERVER);
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("site").asString()).isEqualTo("example-vote-list");
		assertThat(created.body().get("revision").asLong()).isEqualTo(1L);
		String path = base(tenant) + "/" + created.body().get("id").asString();
		assertProblem(create(tenant, "example-vote-list", SERVER), 409, "vote_site_exists");

		Reply updated = tenant.owner().client().put(path,
			"{\"expected_revision\":1,\"name\":\"Renamed\",\"reporter_id\":\"" + SERVER + "\",\"enabled\":false}");
		assertThat(updated.status()).isEqualTo(200);
		assertThat(updated.body().get("name").asString()).isEqualTo("Renamed");
		assertThat(updated.body().get("enabled").asBoolean()).isFalse();
		assertThat(updated.body().get("revision").asLong()).isEqualTo(2L);
		assertProblem(tenant.owner().client().put(path,
			"{\"expected_revision\":1,\"name\":\"Late\",\"reporter_id\":\"" + SERVER + "\",\"enabled\":true}"), 409,
			"version_conflict");

		assertThat(tenant.owner().client().get(base(tenant)).body()).hasSize(1);
		assertThat(tenant.owner().client().delete(path + "?expectedRevision=2").status()).isEqualTo(204);
		assertProblem(tenant.owner().client().get(path), 404, "vote_site_not_found");
	}

	@Test
	void reportersAndSiteNamesAreChecked() throws Exception {
		Tenant tenant = project("checks", "minecraft");
		registerServer(tenant, SERVER);

		assertProblem(create(tenant, "example-vote-list", UUID.randomUUID().toString()), 400, "invalid_reporter");
		assertProblem(create(tenant, "bad/name", SERVER), 400, "invalid_vote_site");
	}

	@Test
	void forgedProjectsOutsidersViewersAndGenericProjectsAreRefused() throws Exception {
		Tenant tenant = project("roles", "minecraft");
		Tenant generic = project("generic", null);
		registerServer(tenant, SERVER);
		Account outsider = accounts().signUp();
		Account viewer = accounts().signUp();
		accounts().addOrgMember(tenant.orgId(), viewer, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, tenant.projectId(), tenant.orgId(), viewer, "VIEWER");
		create(tenant, "example-vote-list", SERVER);

		assertProblem(outsider.client().get(base(tenant)), 404, "project_not_found");
		assertProblem(create(new Tenant(outsider, tenant.orgId(), tenant.projectId()), "other-list", SERVER), 404,
			"project_not_found");
		assertThat(viewer.client().get(base(tenant)).body()).hasSize(1);
		assertProblem(viewer.client().post(base(tenant),
			"{\"site\":\"other-list\",\"name\":\"Other\",\"reporter_id\":\"" + SERVER + "\",\"enabled\":true}"), 403,
			"forbidden");
		assertProblem(generic.owner().client().get(base(generic)), 404, "minecraft_not_enabled");
	}

	@Test
	void twoTenantsCanConfigureTheSameSiteName() throws Exception {
		Tenant first = project("first", "minecraft");
		Tenant second = project("second", "minecraft");
		registerServer(first, SERVER);
		registerServer(second, SERVER);

		assertThat(create(first, "example-vote-list", SERVER).status()).isEqualTo(201);
		assertThat(create(second, "example-vote-list", SERVER).status()).isEqualTo(201);
		assertThat(first.owner().client().get(base(first)).body()).hasSize(1);
		assertThat(second.owner().client().get(base(second)).body()).hasSize(1);
	}
}
