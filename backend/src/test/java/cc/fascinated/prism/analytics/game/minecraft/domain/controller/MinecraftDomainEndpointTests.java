package cc.fascinated.prism.analytics.game.minecraft.domain.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MinecraftDomainEndpointTests extends IntegrationTestBase {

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

	private static String base(Tenant tenant) {
		return "/api/v1/projects/" + tenant.projectId() + "/minecraft/domains";
	}

	private static Reply create(Tenant tenant, String host, String displayName) throws Exception {
		String label = displayName == null ? "" : ",\"display_name\":\"" + displayName + "\"";
		return tenant.owner().client().post(base(tenant), "{\"host\":\"" + host + "\"" + label + "}");
	}

	@Test
	void createNormalisesTheHost() throws Exception {
		Tenant tenant = project("hosts", "minecraft");

		Reply created = create(tenant, "PLAY.Example.COM.", "Main");
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("host").asString()).isEqualTo("play.example.com");
		assertThat(created.body().get("display_name").asString()).isEqualTo("Main");
		assertThat(created.body().get("revision").asLong()).isEqualTo(1L);
	}

	@ParameterizedTest
	@ValueSource(strings = {"10.0.0.1", "example.com/path", "example.com:25565", "bad_host.example", "exa mple.com",
		"-lead.example.com", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.example.com"})
	void createRefusesValuesThatAreNotHostNames(String host) throws Exception {
		assertProblem(create(project("bad-" + UUID.randomUUID().toString().substring(0, 8), "minecraft"), host, null),
			400, "invalid_domain");
	}

	@Test
	void createRefusesReservedWordsAndLongLabels() throws Exception {
		Tenant tenant = project("reserved", "minecraft");

		assertProblem(create(tenant, "unknown", null), 400, "reserved_domain");
		assertProblem(create(tenant, "unattributed", null), 400, "reserved_domain");
		assertProblem(create(tenant, "other.example.com", "x".repeat(65)), 400, "validation_failed");
	}

	@Test
	void duplicateHostsConflictAfterNormalisation() throws Exception {
		Tenant tenant = project("dupes", "minecraft");
		assertThat(create(tenant, "play.example.com", null).status()).isEqualTo(201);

		assertProblem(create(tenant, "Play.Example.com.", "Again"), 409, "domain_exists");
	}

	@Test
	void updateChangesTheHostAndStaleRevisionsAreRefused() throws Exception {
		Tenant tenant = project("rename", "minecraft");
		Reply created = create(tenant, "play.example.com", "Old");
		UUID domainId = UUID.fromString(created.body().get("id").asString());
		String path = base(tenant) + "/" + domainId;

		Reply updated = tenant.owner().client().put(path,
			"{\"host\":\"play.example.net\",\"expected_revision\":1,\"display_name\":\"Main\",\"notes\":\"Survival\"}");
		assertThat(updated.status()).isEqualTo(200);
		assertThat(updated.body().get("host").asString()).isEqualTo("play.example.net");
		assertThat(updated.body().get("display_name").asString()).isEqualTo("Main");
		assertThat(updated.body().get("revision").asLong()).isEqualTo(2L);

		assertProblem(tenant.owner().client().put(path,
			"{\"host\":\"late.example.com\",\"expected_revision\":1,\"display_name\":\"Late\"}"), 409,
			"version_conflict");
		assertThat(tenant.owner().client().get(path).body().get("host").asString()).isEqualTo("play.example.net");
	}

	@Test
	void updateToAListedHostConflicts() throws Exception {
		Tenant tenant = project("rename-clash", "minecraft");
		create(tenant, "play.example.com", null);
		UUID otherId = UUID.fromString(create(tenant, "play.example.net", null).body().get("id").asString());

		assertProblem(tenant.owner().client().put(base(tenant) + "/" + otherId,
			"{\"host\":\"Play.Example.com.\",\"expected_revision\":1}"), 409, "domain_exists");
	}

	@Test
	void aProjectCannotListMoreThanOneHundredDomains() throws Exception {
		Tenant tenant = project("limit", "minecraft");
		for (int index = 0; index < 100; index++) {
			assertThat(create(tenant, "host" + index + ".example.com", null).status()).isEqualTo(201);
		}

		assertProblem(create(tenant, "host100.example.com", null), 409, "domain_limit_reached");
		assertThat(tenant.owner().client().get(base(tenant)).body()).hasSize(100);
	}

	@Test
	void twoTenantsCanLabelTheSameHostAndNeitherSeesTheOther() throws Exception {
		Tenant first = project("first", "minecraft");
		Tenant second = project("second", "minecraft");

		assertThat(create(first, "play.example.com", "First").status()).isEqualTo(201);
		assertThat(create(second, "play.example.com", "Second").status()).isEqualTo(201);

		assertThat(first.owner().client().get(base(first)).body()).hasSize(1);
		assertThat(first.owner().client().get(base(first)).body().get(0).get("display_name").asString())
			.isEqualTo("First");
		assertThat(second.owner().client().get(base(second)).body().get(0).get("display_name").asString())
			.isEqualTo("Second");
	}

	@Test
	void forgedProjectsOutsidersViewersAndGenericProjectsAreRefused() throws Exception {
		Tenant tenant = project("roles", "minecraft");
		Tenant generic = project("generic", null);
		Account outsider = accounts().signUp();
		Account viewer = accounts().signUp();
		accounts().addOrgMember(tenant.orgId(), viewer, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, tenant.projectId(), tenant.orgId(), viewer, "VIEWER");
		create(tenant, "play.example.com", "Main");

		assertProblem(outsider.client().get(base(tenant)), 404, "project_not_found");
		assertProblem(create(new Tenant(outsider, tenant.orgId(), tenant.projectId()), "other.example.com", null), 404,
			"project_not_found");
		assertThat(viewer.client().get(base(tenant)).body()).hasSize(1);
		assertProblem(viewer.client().post(base(tenant), "{\"host\":\"other.example.com\"}"), 403, "forbidden");
		assertProblem(generic.owner().client().get(base(generic)), 404, "minecraft_not_enabled");
	}
}
