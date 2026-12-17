package cc.fascinated.prism.tenancy.org.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OrgEndpointTests extends IntegrationTestBase {

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private static String role(String role) {
		return "{\"role\":\"" + role + "\"}";
	}

	private static String membersPath(UUID orgId, UUID userId) {
		return "/api/v1/orgs/" + orgId + "/members/" + userId;
	}

	private String roleInDatabase(UUID orgId, Account account) {
		return jdbcTemplate.queryForObject("SELECT role FROM org_members WHERE org_id = ? AND user_id = ?",
			String.class, orgId, account.id());
	}

	@Test
	void createMakesCallerOwner() throws Exception {
		Account alice = accounts().signUp();
		Reply reply = alice.client().post("/api/v1/orgs", "{\"name\":\"  Acme  \",\"slug\":\"acme\"}");
		assertThat(reply.status()).isEqualTo(201);
		assertThat(reply.body().get("role").asString()).isEqualTo("OWNER");
		assertThat(reply.body().get("name").asString()).isEqualTo("Acme");
		UUID orgId = UUID.fromString(reply.body().get("id").asString());
		assertThat(roleInDatabase(orgId, alice)).isEqualTo("OWNER");
	}

	@Test
	void duplicateSlugConflicts() throws Exception {
		Account alice = accounts().signUp();
		Account bob = accounts().signUp();
		assertThat(alice.client().post("/api/v1/orgs", "{\"name\":\"A\",\"slug\":\"taken\"}").status()).isEqualTo(201);
		Reply reply = bob.client().post("/api/v1/orgs", "{\"name\":\"B\",\"slug\":\"taken\"}");
		assertThat(reply.status()).isEqualTo(409);
		assertThat(reply.body().get("code").asString()).isEqualTo("slug_taken");

		UUID other = accounts().createOrg(bob);
		Reply rename = bob.client().patch("/api/v1/orgs/" + other, "{\"slug\":\"taken\"}");
		assertThat(rename.status()).isEqualTo(409);
		assertThat(rename.body().get("code").asString()).isEqualTo("slug_taken");
	}

	@Test
	void listShowsOnlyMyOrgsWithMyRole() throws Exception {
		Account alice = accounts().signUp();
		Account bob = accounts().signUp();
		UUID aliceOrg = accounts().createOrg(alice);
		UUID bobOrg = accounts().createOrg(bob);
		accounts().addOrgMember(bobOrg, alice, "MEMBER");

		Reply reply = alice.client().get("/api/v1/orgs");
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).hasSize(2);
		for (var org : reply.body()) {
			String expected = org.get("id").asString().equals(aliceOrg.toString()) ? "OWNER" : "MEMBER";
			assertThat(org.get("role").asString()).isEqualTo(expected);
		}

		Account carol = accounts().signUp();
		assertThat(carol.client().get("/api/v1/orgs").body()).isEmpty();
	}

	@Test
	void nonMemberGetsNotFoundEverywhere() throws Exception {
		Account alice = accounts().signUp();
		Account outsider = accounts().signUp();
		UUID orgId = accounts().createOrg(alice);
		String base = "/api/v1/orgs/" + orgId;

		for (Reply reply : new Reply[] {outsider.client().get(base),
			outsider.client().patch(membersPath(orgId, alice.id()), role("MEMBER"))}) {
			assertThat(reply.status()).isEqualTo(404);
			assertThat(reply.body().get("code").asString()).isEqualTo("org_not_found");
		}
	}

	@Test
	void memberCanReadButNotManage() throws Exception {
		Account owner = accounts().signUp();
		Account member = accounts().signUp();
		Account other = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		accounts().addOrgMember(orgId, member, "MEMBER");
		accounts().addOrgMember(orgId, other, "MEMBER");

		assertThat(member.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(200);
		assertThat(member.client().get("/api/v1/orgs/" + orgId + "/members").body()).hasSize(3);
		Reply rename = member.client().patch("/api/v1/orgs/" + orgId, "{\"name\":\"X\"}");
		assertThat(rename.status()).isEqualTo(403);
		assertThat(rename.body().get("code").asString()).isEqualTo("forbidden");
	}

	@Test
	void adminEditsSettingsAndManagesMembersButNotOwners() throws Exception {
		Account owner = accounts().signUp();
		Account admin = accounts().signUp();
		Account member = accounts().signUp();
		Account secondOwner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		accounts().addOrgMember(orgId, admin, "ADMIN");
		accounts().addOrgMember(orgId, member, "MEMBER");
		accounts().addOrgMember(orgId, secondOwner, "OWNER");

		Reply rename = admin.client().patch("/api/v1/orgs/" + orgId, "{\"name\":\"Renamed\"}");
		assertThat(rename.status()).isEqualTo(200);
		assertThat(rename.body().get("name").asString()).isEqualTo("Renamed");

		assertThat(admin.client().patch(membersPath(orgId, member.id()), role("ADMIN")).status()).isEqualTo(200);
		assertThat(roleInDatabase(orgId, member)).isEqualTo("ADMIN");
		assertThat(admin.client().patch(membersPath(orgId, member.id()), role("OWNER")).status()).isEqualTo(403);
		assertThat(admin.client().patch(membersPath(orgId, member.id()), role("MEMBER")).status()).isEqualTo(403);
		assertThat(admin.client().patch(membersPath(orgId, secondOwner.id()), role("MEMBER")).status()).isEqualTo(403);
		assertThat(admin.client().delete(membersPath(orgId, secondOwner.id())).status()).isEqualTo(403);
		assertThat(roleInDatabase(orgId, secondOwner)).isEqualTo("OWNER");
	}

	@Test
	void ownerChangesAnyRoleAndRemovesMembers() throws Exception {
		Account owner = accounts().signUp();
		Account admin = accounts().signUp();
		Account member = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		accounts().addOrgMember(orgId, admin, "ADMIN");
		accounts().addOrgMember(orgId, member, "MEMBER");

		Reply promoted = owner.client().patch(membersPath(orgId, member.id()), role("OWNER"));
		assertThat(promoted.status()).isEqualTo(200);
		assertThat(promoted.body().get("role").asString()).isEqualTo("OWNER");
		assertThat(owner.client().patch(membersPath(orgId, admin.id()), role("MEMBER")).status()).isEqualTo(200);
		assertThat(owner.client().patch(membersPath(orgId, member.id()), role("ADMIN")).status()).isEqualTo(200);

		assertThat(owner.client().delete(membersPath(orgId, admin.id())).status()).isEqualTo(204);
	}

	@Test
	void ownerSelfProtectionKeepsAnOwnerInTheOrg() throws Exception {
		Account owner = accounts().signUp();
		Account member = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		accounts().addOrgMember(orgId, member, "MEMBER");

		Reply ownRole = owner.client().patch(membersPath(orgId, owner.id()), role("ADMIN"));
		assertThat(ownRole.status()).isEqualTo(409);
		assertThat(ownRole.body().get("code").asString()).isEqualTo("cannot_change_own_role");

		Reply leave = owner.client().delete(membersPath(orgId, owner.id()));
		assertThat(leave.status()).isEqualTo(409);
		assertThat(leave.body().get("code").asString()).isEqualTo("last_owner");
		assertThat(roleInDatabase(orgId, owner)).isEqualTo("OWNER");

		assertThat(owner.client().patch(membersPath(orgId, member.id()), role("OWNER")).status()).isEqualTo(200);
		assertThat(member.client().patch(membersPath(orgId, owner.id()), role("ADMIN")).status()).isEqualTo(200);
		Reply lastLeave = member.client().delete(membersPath(orgId, member.id()));
		assertThat(lastLeave.status()).isEqualTo(409);
		assertThat(lastLeave.body().get("code").asString()).isEqualTo("last_owner");
	}

	@Test
	void memberCanLeave() throws Exception {
		Account owner = accounts().signUp();
		Account member = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		accounts().addOrgMember(orgId, member, "MEMBER");

		assertThat(member.client().delete(membersPath(orgId, member.id())).status()).isEqualTo(204);
		assertThat(member.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(404);
		assertThat(owner.client().get("/api/v1/orgs/" + orgId + "/members").body()).hasSize(1);
	}

	@Test
	void updateChangesNameAndSlug() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		Reply reply = owner.client().patch("/api/v1/orgs/" + orgId, "{\"name\":\"New name\",\"slug\":\"new-slug\"}");
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("slug").asString()).isEqualTo("new-slug");
	}
}
