package cc.fascinated.prism.tenancy.project.controller;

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

class ProjectEndpointTests extends IntegrationTestBase {

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;

	@BeforeEach
	void resetState() {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
	}

	private UUID createProject(Account actor, UUID orgId, String slug) throws Exception {
		Reply reply = actor.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Web\",\"slug\":\"" + slug + "\"}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	private void addProjectMember(UUID projectId, UUID orgId, Account account, String role) {
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, ?)",
			projectId, orgId, account.id(), role);
	}

	private static String role(String role) {
		return "{\"role\":\"" + role + "\"}";
	}

	private static void assertProblem(Reply reply, int status, String code) {
		assertThat(reply.status()).isEqualTo(status);
		assertThat(reply.body().get("code").asString()).isEqualTo(code);
	}

	@Test
	void createUsesDefaultsAndValidatesInput() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"  Web  \",\"slug\":\"web\"}");
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("name").asString()).isEqualTo("Web");
		assertThat(created.body().get("retentionDays").asInt()).isEqualTo(395);
		assertThat(created.body().get("role").asString()).isEqualTo("ADMIN");
		assertThat(created.body().get("archivedAt").isNull()).isTrue();

		Reply custom = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Api\",\"slug\":\"api\",\"retentionDays\":30}");
		assertThat(custom.body().get("retentionDays").asInt()).isEqualTo(30);

		for (String body : new String[] {"{\"name\":\"\",\"slug\":\"abc\"}", "{\"name\":\"A\",\"slug\":\"Bad Slug\"}",
			"{\"name\":\"A\",\"slug\":\"ab\"}", "{\"name\":\"A\",\"slug\":\"abc\",\"retentionDays\":0}",
			"{\"name\":\"A\",\"slug\":\"abc\",\"retentionDays\":1826}"}) {
			assertProblem(owner.client().post("/api/v1/orgs/" + orgId + "/projects", body), 400, "validation_failed");
		}
	}

	@Test
	void onlyOrgOwnersAndAdminsCreateProjects() throws Exception {
		Account owner = accounts.signUp();
		Account admin = accounts.signUp();
		Account member = accounts.signUp();
		Account outsider = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, admin, "ADMIN");
		accounts.addOrgMember(orgId, member, "MEMBER");
		String body = "{\"name\":\"Web\",\"slug\":\"web-%s\"}";
		String path = "/api/v1/orgs/" + orgId + "/projects";

		assertThat(admin.client().post(path, body.formatted("a")).status()).isEqualTo(201);
		assertProblem(member.client().post(path, body.formatted("b")), 403, "forbidden");
		assertProblem(outsider.client().post(path, body.formatted("c")), 404, "org_not_found");
	}

	@Test
	void listShowsAllToOrgAdminsAndOnlyMembershipsToOthers() throws Exception {
		Account owner = accounts.signUp();
		Account admin = accounts.signUp();
		Account member = accounts.signUp();
		Account outsider = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, admin, "ADMIN");
		accounts.addOrgMember(orgId, member, "MEMBER");
		UUID visible = createProject(owner, orgId, "visible");
		createProject(owner, orgId, "hidden");
		addProjectMember(visible, orgId, member, "EDITOR");
		String path = "/api/v1/orgs/" + orgId + "/projects";

		assertThat(owner.client().get(path).body()).hasSize(2);
		Reply adminList = admin.client().get(path);
		assertThat(adminList.body()).hasSize(2);
		assertThat(adminList.body().get(0).get("role").asString()).isEqualTo("ADMIN");
		Reply memberList = member.client().get(path);
		assertThat(memberList.body()).hasSize(1);
		assertThat(memberList.body().get(0).get("slug").asString()).isEqualTo("visible");
		assertThat(memberList.body().get(0).get("role").asString()).isEqualTo("EDITOR");
		assertProblem(outsider.client().get(path), 404, "org_not_found");
	}

	@Test
	void orgAdminIsImplicitProjectAdminAndHiddenProjectsAre404() throws Exception {
		Account owner = accounts.signUp();
		Account admin = accounts.signUp();
		Account member = accounts.signUp();
		Account viewer = accounts.signUp();
		Account outsider = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, admin, "ADMIN");
		accounts.addOrgMember(orgId, member, "MEMBER");
		accounts.addOrgMember(orgId, viewer, "MEMBER");
		UUID projectId = createProject(owner, orgId, "web");
		addProjectMember(projectId, orgId, viewer, "VIEWER");
		String path = "/api/v1/projects/" + projectId;

		Reply adminGet = admin.client().get(path);
		assertThat(adminGet.status()).isEqualTo(200);
		assertThat(adminGet.body().get("role").asString()).isEqualTo("ADMIN");
		assertThat(admin.client().patch(path, "{\"name\":\"Renamed\"}").status()).isEqualTo(200);

		assertThat(viewer.client().get(path).body().get("role").asString()).isEqualTo("VIEWER");
		assertProblem(viewer.client().patch(path, "{\"name\":\"X\"}"), 403, "forbidden");
		assertProblem(viewer.client().post(path + "/archive", null), 403, "forbidden");

		for (BrowserClient hidden : new BrowserClient[] {member.client(), outsider.client()}) {
			assertProblem(hidden.get(path), 404, "project_not_found");
			assertProblem(hidden.patch(path, "{\"name\":\"X\"}"), 404, "project_not_found");
		}
		assertProblem(owner.client().get("/api/v1/projects/" + UUID.randomUUID()), 404, "project_not_found");
	}

	@Test
	void updateChangesFieldsAndChecksSlugAndRetention() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web");
		createProject(owner, orgId, "taken");
		String path = "/api/v1/projects/" + projectId;

		Reply updated = owner.client().patch(path, "{\"name\":\"New\",\"slug\":\"new-slug\",\"retentionDays\":1825}");
		assertThat(updated.status()).isEqualTo(200);
		assertThat(updated.body().get("slug").asString()).isEqualTo("new-slug");
		assertThat(updated.body().get("retentionDays").asInt()).isEqualTo(1825);
		assertThat(jdbcTemplate.queryForObject("SELECT retention_days FROM projects WHERE id = ?", Integer.class,
			projectId)).isEqualTo(1825);

		assertProblem(owner.client().patch(path, "{\"slug\":\"taken\"}"), 409, "slug_taken");
		for (String body : new String[] {"{\"retentionDays\":0}", "{\"retentionDays\":1826}", "{\"name\":\"  \"}",
			"{\"slug\":\"Bad Slug\"}"}) {
			assertProblem(owner.client().patch(path, body), 400, "validation_failed");
		}
	}

	@Test
	void slugsAreUniquePerOrgOnly() throws Exception {
		Account owner = accounts.signUp();
		UUID firstOrg = accounts.createOrg(owner);
		UUID secondOrg = accounts.createOrg(owner);
		createProject(owner, firstOrg, "web");
		assertProblem(owner.client().post("/api/v1/orgs/" + firstOrg + "/projects",
			"{\"name\":\"Again\",\"slug\":\"web\"}"), 409, "slug_taken");
		createProject(owner, secondOrg, "web");
	}

	@Test
	void membersCanBeAddedChangedAndRemoved() throws Exception {
		Account owner = accounts.signUp();
		Account member = accounts.signUp();
		Account outsider = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, member, "MEMBER");
		UUID projectId = createProject(owner, orgId, "web");
		String path = "/api/v1/projects/" + projectId + "/members";

		Reply added = owner.client().post(path, "{\"userId\":\"" + member.id() + "\",\"role\":\"VIEWER\"}");
		assertThat(added.status()).isEqualTo(201);
		assertThat(added.body().get("role").asString()).isEqualTo("VIEWER");
		assertThat(member.client().get("/api/v1/projects/" + projectId).status()).isEqualTo(200);
		assertThat(member.client().get(path).body()).hasSize(1);
		assertProblem(owner.client().post(path, "{\"userId\":\"" + member.id() + "\",\"role\":\"EDITOR\"}"), 409,
			"already_member");

		Reply changed = owner.client().patch(path + "/" + member.id(), role("ADMIN"));
		assertThat(changed.status()).isEqualTo(200);
		assertThat(changed.body().get("role").asString()).isEqualTo("ADMIN");
		assertThat(member.client().patch("/api/v1/projects/" + projectId, "{\"name\":\"By member\"}").status())
			.isEqualTo(200);

		assertThat(owner.client().delete(path + "/" + member.id()).status()).isEqualTo(204);
		assertProblem(owner.client().delete(path + "/" + member.id()), 404, "member_not_found");
		assertProblem(owner.client().patch(path + "/" + member.id(), role("VIEWER")), 404, "member_not_found");
		assertProblem(member.client().get("/api/v1/projects/" + projectId), 404, "project_not_found");
		assertProblem(outsider.client().get(path), 404, "project_not_found");
	}

	@Test
	void onlyOrgMembersCanBeAddedAndOnlyProjectAdminsManage() throws Exception {
		Account owner = accounts.signUp();
		Account editor = accounts.signUp();
		Account stranger = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, editor, "MEMBER");
		UUID projectId = createProject(owner, orgId, "web");
		addProjectMember(projectId, orgId, editor, "EDITOR");
		String path = "/api/v1/projects/" + projectId + "/members";

		assertProblem(owner.client().post(path, "{\"userId\":\"" + stranger.id() + "\",\"role\":\"VIEWER\"}"), 404,
			"member_not_found");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM project_members WHERE user_id = ?",
			Integer.class, stranger.id())).isZero();
		assertProblem(editor.client().post(path, "{\"userId\":\"" + owner.id() + "\",\"role\":\"VIEWER\"}"), 403,
			"forbidden");
		assertProblem(editor.client().delete(path + "/" + editor.id()), 403, "forbidden");
		assertThat(editor.client().get(path).status()).isEqualTo(200);
	}

	@Test
	void removingAnOrgMemberRemovesTheirProjectAccess() throws Exception {
		Account owner = accounts.signUp();
		Account member = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, member, "MEMBER");
		UUID projectId = createProject(owner, orgId, "web");
		addProjectMember(projectId, orgId, member, "VIEWER");

		assertThat(owner.client().delete("/api/v1/orgs/" + orgId + "/members/" + member.id()).status()).isEqualTo(204);
		assertThat(owner.client().get("/api/v1/projects/" + projectId + "/members").body()).isEmpty();
	}

	@Test
	void archiveMakesProjectReadOnlyAndUnarchiveRestores() throws Exception {
		Account owner = accounts.signUp();
		Account member = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, member, "MEMBER");
		UUID projectId = createProject(owner, orgId, "web");
		String path = "/api/v1/projects/" + projectId;

		Reply archived = owner.client().post(path + "/archive", null);
		assertThat(archived.status()).isEqualTo(200);
		assertThat(archived.body().get("archivedAt").isNull()).isFalse();
		assertThat(owner.client().post(path + "/archive", null).status()).isEqualTo(200);
		assertThat(owner.client().get(path).status()).isEqualTo(200);

		assertProblem(owner.client().patch(path, "{\"name\":\"X\"}"), 409, "project_archived");
		assertProblem(owner.client().post(path + "/members", "{\"userId\":\"" + member.id() + "\",\"role\":\"VIEWER\"}"),
			409, "project_archived");
		assertProblem(owner.client().post(path + "/api-keys", "{\"name\":\"k\",\"kind\":\"SECRET\"}"), 409,
			"project_archived");

		Reply restored = owner.client().post(path + "/unarchive", null);
		assertThat(restored.status()).isEqualTo(200);
		assertThat(restored.body().get("archivedAt").isNull()).isTrue();
		assertThat(owner.client().patch(path, "{\"name\":\"X\"}").status()).isEqualTo(200);
	}

	@Test
	void archiveNeedsProjectAdmin() throws Exception {
		Account owner = accounts.signUp();
		Account editor = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, editor, "MEMBER");
		UUID projectId = createProject(owner, orgId, "web");
		addProjectMember(projectId, orgId, editor, "EDITOR");
		assertProblem(editor.client().post("/api/v1/projects/" + projectId + "/archive", null), 403, "forbidden");
		assertProblem(editor.client().post("/api/v1/projects/" + projectId + "/unarchive", null), 403, "forbidden");
	}

	@Test
	void stateChangesNeedCsrfToken() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web");
		String path = "/api/v1/projects/" + projectId;
		assertThat(owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"A\",\"slug\":\"abc\"}", false)
			.status()).isEqualTo(403);
		assertThat(owner.client().patch(path, "{\"name\":\"X\"}", false).status()).isEqualTo(403);
		assertThat(owner.client().post(path + "/archive", null, false).status()).isEqualTo(403);
		assertThat(owner.client().post(path + "/members", "{}", false).status()).isEqualTo(403);
		assertThat(owner.client().delete(path + "/members/" + owner.id(), false).status()).isEqualTo(403);
	}

	@Test
	void requestsWithoutSessionAreUnauthorized() throws Exception {
		BrowserClient anonymous = new BrowserClient(port);
		anonymous.get("/api/v1/setup/status");
		UUID id = UUID.randomUUID();
		assertThat(anonymous.get("/api/v1/orgs/" + id + "/projects").status()).isEqualTo(401);
		assertThat(anonymous.post("/api/v1/orgs/" + id + "/projects", "{\"name\":\"A\",\"slug\":\"abc\"}").status())
			.isEqualTo(401);
		assertThat(anonymous.get("/api/v1/projects/" + id).status()).isEqualTo(401);
		assertThat(anonymous.get("/api/v1/projects/" + id + "/members").status()).isEqualTo(401);
		assertThat(anonymous.get("/api/v1/projects/" + id + "/api-keys").status()).isEqualTo(401);
	}
}
