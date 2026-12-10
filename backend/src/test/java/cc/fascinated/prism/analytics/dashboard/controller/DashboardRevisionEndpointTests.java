package cc.fascinated.prism.analytics.dashboard.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.config.DashboardProperties;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class DashboardRevisionEndpointTests extends IntegrationTestBase {

	private static final String PANEL = "{\"id\":\"p1\",\"title\":\"Orders\",\"type\":\"timeseries\","
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},\"query\":{\"event_name\":\"order\",\"aggregation\":\"count\"}}";
	private static final String DEFINITION = "{\"schema_version\":12,\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},"
		+ "\"refresh\":\"1m\",\"panels\":[" + PANEL + "]}";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private DashboardProperties properties;

	private Account owner;
	private Account editor;
	private Account viewer;
	private UUID orgId;
	private UUID projectId;
	private String path;

	@BeforeEach
	void seed() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		editor = accounts.signUp();
		viewer = accounts.signUp();
		orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, editor, "MEMBER");
		accounts.addOrgMember(orgId, viewer, "MEMBER");
		Reply project = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}");
		projectId = UUID.fromString(project.body().get("id").asString());
		addProjectMember(editor, "EDITOR");
		addProjectMember(viewer, "VIEWER");
		path = "/api/v1/projects/" + projectId + "/dashboards";
	}

	private void addProjectMember(Account account, String role) {
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, ?)",
			projectId, orgId, account.id(), role);
	}

	private static String definitionWithRefresh(String refresh) {
		return DEFINITION.replace("\"refresh\":\"1m\"", "\"refresh\":\"" + refresh + "\"");
	}

	private static String body(String name, String definition) {
		return "{\"name\":\"" + name + "\",\"definition\":" + definition + "}";
	}

	private static String update(String name, String definition, int version) {
		return "{\"name\":\"" + name + "\",\"definition\":" + definition + ",\"version\":" + version + "}";
	}

	private String create(Account actor, String name) throws Exception {
		Reply reply = actor.client().post(path, body(name, DEFINITION));
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(201);
		return reply.body().get("id").asString();
	}

	private int save(Account actor, String id, String name, String definition, int version) throws Exception {
		Reply reply = actor.client().put(path + "/" + id, update(name, definition, version));
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body().get("version").asInt();
	}

	private static void assertProblem(Reply reply, int status, String code) {
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(status);
		assertThat(reply.body().get("code").asString()).isEqualTo(code);
	}

	@Test
	void createAndChangingUpdatesAddRevisionsButNoOpSavesDoNot() throws Exception {
		String id = create(editor, "Overview");
		Reply first = viewer.client().get(path + "/" + id + "/revisions");
		assertThat(first.status()).isEqualTo(200);
		assertThat(first.body().get("revisions")).hasSize(1);
		assertThat(first.body().get("revisions").get(0).get("number").asInt()).isEqualTo(1);
		assertThat(first.body().get("revisions").get(0).get("authorId").asString()).isEqualTo(editor.id().toString());
		assertThat(first.body().get("revisions").get(0).get("authorEmail").asString()).contains("@");
		assertThat(first.body().get("revisions").get(0).has("definition")).isFalse();
		assertThat(first.body().get("nextCursor").isNull()).isTrue();

		int version = save(editor, id, "Overview", DEFINITION, 1);
		assertThat(viewer.client().get(path + "/" + id + "/revisions").body().get("revisions")).hasSize(1);
		version = save(editor, id, "Overview", definitionWithRefresh("5m"), version);
		version = save(owner, id, "Renamed", definitionWithRefresh("5m"), version);

		Reply list = viewer.client().get(path + "/" + id + "/revisions");
		assertThat(list.body().get("revisions")).hasSize(3);
		assertThat(list.body().get("revisions").get(0).get("number").asInt()).isEqualTo(3);
		assertThat(list.body().get("revisions").get(0).get("name").asString()).isEqualTo("Renamed");
		assertThat(list.body().get("revisions").get(0).get("authorId").asString()).isEqualTo(owner.id().toString());
		assertThat(list.body().get("revisions").get(2).get("number").asInt()).isEqualTo(1);
		assertThat(list.body().get("revisions").get(0).get("restoredFrom").isNull()).isTrue();
	}

	@Test
	void listPagesWithACursorAndRejectsBadInput() throws Exception {
		String id = create(editor, "Overview");
		int version = 1;
		for (int index = 0; index < 4; index++) {
			version = save(editor, id, "Overview " + index, DEFINITION, version);
		}
		Reply firstPage = viewer.client().get(path + "/" + id + "/revisions?limit=2");
		assertThat(firstPage.body().get("revisions")).hasSize(2);
		assertThat(firstPage.body().get("revisions").get(0).get("number").asInt()).isEqualTo(5);
		String cursor = firstPage.body().get("nextCursor").asString();
		Reply secondPage = viewer.client().get(path + "/" + id + "/revisions?limit=2&cursor=" + cursor);
		assertThat(secondPage.body().get("revisions").get(0).get("number").asInt()).isEqualTo(3);
		Reply lastPage = viewer.client().get(path + "/" + id + "/revisions?limit=2&cursor="
			+ secondPage.body().get("nextCursor").asString());
		assertThat(lastPage.body().get("revisions")).hasSize(1);
		assertThat(lastPage.body().get("nextCursor").isNull()).isTrue();

		assertProblem(viewer.client().get(path + "/" + id + "/revisions?limit=0"), 400, "invalid_revision_query");
		assertProblem(viewer.client().get(path + "/" + id + "/revisions?limit=" + (properties.revisionsMaxLimit() + 1)),
			400, "invalid_revision_query");
		assertProblem(viewer.client().get(path + "/" + id + "/revisions?cursor=abc"), 400, "invalid_revision_query");
	}

	@Test
	void getReturnsTheDefinitionAndMissingRevisionsAreNotFound() throws Exception {
		String id = create(editor, "Overview");
		Reply revision = viewer.client().get(path + "/" + id + "/revisions/1");
		assertThat(revision.status()).isEqualTo(200);
		assertThat(revision.body().get("number").asInt()).isEqualTo(1);
		assertThat(revision.body().get("name").asString()).isEqualTo("Overview");
		assertThat(revision.body().get("definition").get("panels").get(0).get("id").asString()).isEqualTo("p1");
		assertProblem(viewer.client().get(path + "/" + id + "/revisions/9"), 404, "revision_not_found");
		assertProblem(viewer.client().get(path + "/" + UUID.randomUUID() + "/revisions"), 404, "dashboard_not_found");
	}

	@Test
	void restoreCreatesANewRevisionAndKeepsHistory() throws Exception {
		String id = create(editor, "Overview");
		int version = save(editor, id, "Overview", definitionWithRefresh("5m"), 1);
		save(editor, id, "Second", definitionWithRefresh("5m"), version);

		Reply restored = owner.client().post(path + "/" + id + "/revisions/1/restore", "");
		assertThat(restored.status()).as(String.valueOf(restored.body())).isEqualTo(200);
		assertThat(restored.body().get("name").asString()).isEqualTo("Overview");
		assertThat(restored.body().get("definition").get("refresh").asString()).isEqualTo("1m");
		assertThat(restored.body().get("version").asInt()).isEqualTo(4);

		Reply list = viewer.client().get(path + "/" + id + "/revisions");
		assertThat(list.body().get("revisions")).hasSize(4);
		assertThat(list.body().get("revisions").get(0).get("number").asInt()).isEqualTo(4);
		assertThat(list.body().get("revisions").get(0).get("restoredFrom").asInt()).isEqualTo(1);
		assertThat(list.body().get("revisions").get(0).get("authorId").asString()).isEqualTo(owner.id().toString());
		assertThat(viewer.client().get(path + "/" + id + "/revisions/2").body().get("name").asString())
			.isEqualTo("Overview");
		assertThat(jdbcTemplate.queryForObject("""
			SELECT count(*) FROM audit_events WHERE action = 'dashboard.restored' AND target_id = ?""", Integer.class,
			id)).isEqualTo(1);
		assertProblem(owner.client().post(path + "/" + id + "/revisions/42/restore", ""), 404, "revision_not_found");
	}

	@Test
	void restoreRefusesANameThatAnotherDashboardNowUses() throws Exception {
		String id = create(editor, "Overview");
		save(editor, id, "Renamed", DEFINITION, 1);
		create(editor, "Overview");
		assertProblem(editor.client().post(path + "/" + id + "/revisions/1/restore", ""), 409, "name_taken");
		assertThat(viewer.client().get(path + "/" + id + "/revisions").body().get("revisions")).hasSize(2);
	}

	@Test
	void restoreRefusesARevisionThatNoLongerValidates() throws Exception {
		String id = create(editor, "Overview");
		save(editor, id, "Overview", definitionWithRefresh("5m"), 1);
		jdbcTemplate.update("""
			UPDATE dashboard_revisions SET definition = jsonb_set(definition, '{panels,0,query,aggregation}', '"bogus"')
			WHERE dashboard_id = ?::uuid AND revision_number = 1""", id);
		Reply reply = editor.client().post(path + "/" + id + "/revisions/1/restore", "");
		assertProblem(reply, 422, "revision_not_restorable");
		assertThat(viewer.client().get(path + "/" + id + "/revisions").body().get("revisions")).hasSize(2);
	}

	@Test
	void onlyTheNewestRevisionsAreKept() throws Exception {
		String id = create(editor, "Overview");
		int version = 1;
		int saves = properties.maxRevisions() + 2;
		for (int index = 0; index < saves; index++) {
			version = save(editor, id, "Overview " + index, DEFINITION, version);
		}
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM dashboard_revisions WHERE dashboard_id = ?::uuid",
			Integer.class, id)).isEqualTo(properties.maxRevisions());
		Reply list = viewer.client().get(path + "/" + id + "/revisions?limit=" + properties.revisionsMaxLimit());
		assertThat(list.body().get("revisions").get(0).get("number").asInt()).isEqualTo(saves + 1);
		assertThat(list.body().get("revisions").get(properties.maxRevisions() - 1).get("number").asInt())
			.isEqualTo(saves + 1 - properties.maxRevisions() + 1);
		assertProblem(viewer.client().get(path + "/" + id + "/revisions/1"), 404, "revision_not_found");
	}

	@Test
	void permissionsFollowTheDashboard() throws Exception {
		String id = create(editor, "Overview");
		assertProblem(viewer.client().post(path + "/" + id + "/revisions/1/restore", ""), 403, "forbidden");
		Account outsider = new AccountFixtures(port, jdbcTemplate, passwordEncoder).signUp();
		assertThat(outsider.client().get(path + "/" + id + "/revisions").status()).isEqualTo(404);
		assertThat(outsider.client().get(path + "/" + id + "/revisions/1").status()).isEqualTo(404);
		assertThat(outsider.client().post(path + "/" + id + "/revisions/1/restore", "").status()).isEqualTo(404);
	}

	@Test
	void revisionsOfAnotherProjectsDashboardAreNotFound() throws Exception {
		String id = create(editor, "Overview");
		Reply other = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Other\",\"slug\":\"other\"}");
		String otherPath = "/api/v1/projects/" + other.body().get("id").asString() + "/dashboards/" + id + "/revisions";
		assertProblem(owner.client().get(otherPath), 404, "dashboard_not_found");
		assertProblem(owner.client().get(otherPath + "/1"), 404, "dashboard_not_found");
		assertProblem(owner.client().post(otherPath + "/1/restore", ""), 404, "dashboard_not_found");
	}

	@Test
	void deletingTheDashboardDeletesItsRevisions() throws Exception {
		String id = create(editor, "Overview");
		save(editor, id, "Overview", definitionWithRefresh("5m"), 1);
		assertThat(owner.client().delete(path + "/" + id).status()).isEqualTo(204);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM dashboard_revisions WHERE dashboard_id = ?::uuid",
			Integer.class, id)).isZero();
	}
}
