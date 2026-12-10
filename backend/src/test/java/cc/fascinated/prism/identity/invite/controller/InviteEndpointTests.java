package cc.fascinated.prism.identity.invite.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MailpitClient.Mail;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class InviteEndpointTests extends IntegrationTestBase {

	private static final String PASSWORD = "a-brand-new-passphrase";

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

	private BrowserClient anonymous() throws Exception {
		BrowserClient client = new BrowserClient(port);
		client.get("/api/v1/setup/status");
		return client;
	}

	private static String newEmail() {
		return "invitee-" + UUID.randomUUID() + "@example.com";
	}

	private String emailOf(Account account) {
		return jdbcTemplate.queryForObject("SELECT email FROM users WHERE id = ?", String.class, account.id());
	}

	private static String invitesPath(UUID orgId) {
		return "/api/v1/orgs/" + orgId + "/invites";
	}

	private static String inviteBody(String email, String role, String grants) {
		return "{\"email\":\"" + email + "\",\"orgRole\":\"" + role + "\""
			+ (grants == null ? "" : ",\"projectGrants\":" + grants) + "}";
	}

	private static String acceptBody(String token, String name, String password) {
		return "{\"token\":\"" + token + "\"" + (name == null ? "" : ",\"name\":\"" + name + "\"")
			+ (password == null ? "" : ",\"password\":\"" + password + "\"") + "}";
	}

	private UUID createProject(Account actor, UUID orgId, String slug) throws Exception {
		Reply reply = actor.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Web\",\"slug\":\"" + slug + "\"}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	private UUID invite(Account actor, UUID orgId, String email, String role) throws Exception {
		Reply reply = actor.client().post(invitesPath(orgId), inviteBody(email, role, null));
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	private String tokenOfLatestMail(String email, int mailCount) throws Exception {
		return mailpit().awaitMails(email, mailCount).getLast().token();
	}

	private static void assertProblem(Reply reply, int status, String code) {
		assertThat(reply.status()).isEqualTo(status);
		assertThat(reply.contentType()).startsWith("application/problem+json");
		assertThat(reply.body().get("code").asString()).isEqualTo(code);
	}

	@Test
	void ownerInvitesSomeoneWhoAcceptsAndGetsTheOrgRoleAndProjectGrants() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web");
		String email = newEmail();

		Reply created = owner.client().post(invitesPath(orgId),
			inviteBody(email, "MEMBER", "[{\"projectId\":\"" + projectId + "\",\"role\":\"EDITOR\"}]"));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("email").asString()).isEqualTo(email);
		assertThat(created.body().get("orgRole").asString()).isEqualTo("MEMBER");
		assertThat(created.body().get("expired").asBoolean()).isFalse();
		assertThat(created.body().get("projectGrants").get(0).get("projectName").asString()).isEqualTo("Web");

		String token = tokenOfLatestMail(email, 1);
		Mail mail = mailpit().mailsTo(email).getFirst();
		String link = "http://localhost:3000/accept-invite?token=" + token;
		assertThat(mail.subject()).isEqualTo("You're invited to join an organisation on Prism");
		assertThat(mail.text()).contains(link).contains("Seed invited you to join Acme").contains("7 days");
		assertThat(mail.html()).contains("href=\"" + link + "\"");

		BrowserClient invitee = anonymous();
		Reply preview = invitee.get("/api/v1/auth/accept-invite?token=" + token);
		assertThat(preview.status()).isEqualTo(200);
		assertThat(preview.body().get("orgName").asString()).isEqualTo("Acme");
		assertThat(preview.body().get("invitedByName").asString()).isEqualTo("Seed");
		assertThat(preview.body().get("email").asString()).isEqualTo(email);
		assertThat(preview.body().get("hasAccount").asBoolean()).isFalse();

		Reply accepted = invitee.post("/api/v1/auth/accept-invite", acceptBody(token, "Ivy", PASSWORD));
		assertThat(accepted.status()).isEqualTo(200);
		assertThat(accepted.body().get("orgId").asString()).isEqualTo(orgId.toString());
		assertThat(accepted.body().get("user").get("displayName").asString()).isEqualTo("Ivy");
		assertThat(invitee.get("/api/v1/auth/me").status()).isEqualTo(200);
		assertThat(jdbcTemplate.queryForObject("SELECT email_verified_at IS NOT NULL FROM users WHERE email = ?",
			Boolean.class, email)).isTrue();
		UUID userId = UUID.fromString(accepted.body().get("user").get("id").asString());
		assertThat(jdbcTemplate.queryForObject("SELECT role FROM org_members WHERE org_id = ? AND user_id = ?",
			String.class, orgId, userId)).isEqualTo("MEMBER");
		assertThat(jdbcTemplate.queryForObject("SELECT role FROM project_members WHERE project_id = ? AND user_id = ?",
			String.class, projectId, userId)).isEqualTo("EDITOR");
		assertThat(owner.client().get(invitesPath(orgId)).body()).isEmpty();
		assertThat(anonymous().post("/api/v1/auth/login",
			"{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}").status()).isEqualTo(200);
	}

	@Test
	void anInviteWorksOnceAndOnlyTheTokenHashIsStored() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		String email = newEmail();
		invite(owner, orgId, email, "ADMIN");
		String token = tokenOfLatestMail(email, 1);

		List<byte[]> hashes = jdbcTemplate.query("SELECT token_hash FROM invites", (row, index) -> row.getBytes(1));
		assertThat(hashes).hasSize(1);
		assertThat(hashes.getFirst()).isEqualTo(HashUtils.sha256(token));
		assertThat(anonymous().post("/api/v1/auth/accept-invite", acceptBody(token, null, PASSWORD)).status())
			.isEqualTo(200);
		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody(token, null, PASSWORD)), 400,
			"invalid_token");
		assertProblem(anonymous().get("/api/v1/auth/accept-invite?token=" + token), 400, "invalid_token");
		assertThat(jdbcTemplate.queryForObject("SELECT display_name FROM users WHERE email = ?", String.class, email))
			.isEqualTo(email.substring(0, email.indexOf('@')));
		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody("not-a-real-token", null, PASSWORD)),
			400, "invalid_token");
	}

	@Test
	void aNewAccountNeedsAValidPassword() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		String email = newEmail();
		invite(owner, orgId, email, "MEMBER");
		String token = tokenOfLatestMail(email, 1);

		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody(token, null, null)), 400,
			"password_required");
		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody(token, null, "short")), 400,
			"validation_failed");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email))
			.isZero();
		assertThat(anonymous().post("/api/v1/auth/accept-invite", acceptBody(token, null, PASSWORD)).status())
			.isEqualTo(200);
	}

	@Test
	void anExistingAccountMustBeSignedInAsTheInvitedAddress() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Account existing = accounts.signUp();
		Account stranger = accounts.signUp();
		String email = emailOf(existing);
		invite(owner, orgId, email, "MEMBER");
		String token = tokenOfLatestMail(email, 1);

		Reply preview = anonymous().get("/api/v1/auth/accept-invite?token=" + token);
		assertThat(preview.body().get("hasAccount").asBoolean()).isTrue();
		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody(token, null, PASSWORD)), 401,
			"sign_in_required");
		assertProblem(stranger.client().post("/api/v1/auth/accept-invite", acceptBody(token, null, null)), 403,
			"wrong_account");

		Reply accepted = existing.client().post("/api/v1/auth/accept-invite", acceptBody(token, null, null));
		assertThat(accepted.status()).isEqualTo(200);
		assertThat(accepted.body().get("user").get("id").asString()).isEqualTo(existing.id().toString());
		assertThat(jdbcTemplate.queryForObject("SELECT role FROM org_members WHERE org_id = ? AND user_id = ?",
			String.class, orgId, existing.id())).isEqualTo("MEMBER");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM org_members WHERE user_id = ?", Long.class,
			stranger.id())).isZero();
	}

	@Test
	void onlyOwnersAndAdminsManageInvites() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Account admin = accounts.signUp();
		accounts.addOrgMember(orgId, admin, "ADMIN");
		Account member = accounts.signUp();
		accounts.addOrgMember(orgId, member, "MEMBER");
		Account outsider = accounts.signUp();
		String email = newEmail();
		UUID inviteId = invite(admin, orgId, email, "ADMIN");

		for (Account denied : List.of(member)) {
			assertProblem(denied.client().post(invitesPath(orgId), inviteBody(newEmail(), "MEMBER", null)), 403,
				"forbidden");
			assertProblem(denied.client().get(invitesPath(orgId)), 403, "forbidden");
			assertProblem(denied.client().post(invitesPath(orgId) + "/" + inviteId + "/resend", "{}"), 403,
				"forbidden");
			assertProblem(denied.client().delete(invitesPath(orgId) + "/" + inviteId), 403, "forbidden");
		}
		assertProblem(outsider.client().get(invitesPath(orgId)), 404, "org_not_found");
		assertProblem(outsider.client().post(invitesPath(orgId), inviteBody(newEmail(), "MEMBER", null)), 404,
			"org_not_found");
		assertThat(anonymous().get(invitesPath(orgId)).status()).isEqualTo(401);
		assertThat(owner.client().get(invitesPath(orgId)).body()).hasSize(1);
		assertThat(admin.client().get(invitesPath(orgId)).body().get(0).get("invitedByName").asString())
			.isEqualTo("Seed");
		assertThat(owner.client().post(invitesPath(orgId), inviteBody(newEmail(), "MEMBER", null), false).status())
			.isEqualTo(403);
	}

	@Test
	void ownershipCannotBeInvitedAndBadInputIsRejected() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);

		assertProblem(owner.client().post(invitesPath(orgId), inviteBody(newEmail(), "OWNER", null)), 400,
			"unreadable_body");
		for (String body : List.of(inviteBody("not-an-email", "MEMBER", null),
			"{\"email\":\"" + newEmail() + "\"}")) {
			assertProblem(owner.client().post(invitesPath(orgId), body), 400, "validation_failed");
		}
	}

	@Test
	void anExistingMemberCannotBeInvited() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Account member = accounts.signUp();
		accounts.addOrgMember(orgId, member, "MEMBER");

		assertProblem(owner.client().post(invitesPath(orgId), inviteBody(emailOf(member).toUpperCase(), "MEMBER", null)),
			409, "invite_already_member");

		Account later = accounts.signUp();
		String email = emailOf(later);
		invite(owner, orgId, email, "MEMBER");
		String token = tokenOfLatestMail(email, 1);
		accounts.addOrgMember(orgId, later, "ADMIN");
		assertProblem(later.client().post("/api/v1/auth/accept-invite", acceptBody(token, null, null)), 409,
			"invite_already_member");
	}

	@Test
	void anExpiredInviteIsRejectedUntilItIsResentWithANewLink() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		String email = newEmail();
		UUID inviteId = invite(owner, orgId, email, "MEMBER");
		String oldToken = tokenOfLatestMail(email, 1);
		jdbcTemplate.update("UPDATE invites SET expires_at = now() - interval '1 minute'");

		assertProblem(anonymous().get("/api/v1/auth/accept-invite?token=" + oldToken), 410, "token_expired");
		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody(oldToken, null, PASSWORD)), 410,
			"token_expired");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email))
			.isZero();
		Reply listed = owner.client().get(invitesPath(orgId));
		assertThat(listed.body().get(0).get("expired").asBoolean()).isTrue();

		Reply resent = owner.client().post(invitesPath(orgId) + "/" + inviteId + "/resend", "{}");
		assertThat(resent.status()).isEqualTo(200);
		assertThat(resent.body().get("expired").asBoolean()).isFalse();
		String newToken = tokenOfLatestMail(email, 2);
		assertThat(newToken).isNotEqualTo(oldToken);
		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody(oldToken, null, PASSWORD)), 400,
			"invalid_token");
		assertThat(anonymous().post("/api/v1/auth/accept-invite", acceptBody(newToken, null, PASSWORD)).status())
			.isEqualTo(200);
	}

	@Test
	void inviteLinksExpireAfterTheConfiguredLifetime() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		invite(owner, orgId, newEmail(), "MEMBER");

		assertThat(jdbcTemplate.queryForObject(
			"SELECT round(extract(epoch FROM expires_at - created_at) / 3600) FROM invites", Long.class))
			.isEqualTo(7L * 24);
	}

	@Test
	void aRevokedInviteStopsWorking() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		String email = newEmail();
		UUID inviteId = invite(owner, orgId, email, "MEMBER");
		String token = tokenOfLatestMail(email, 1);

		assertThat(owner.client().delete(invitesPath(orgId) + "/" + inviteId).status()).isEqualTo(204);
		assertProblem(anonymous().post("/api/v1/auth/accept-invite", acceptBody(token, null, PASSWORD)), 400,
			"invalid_token");
		assertProblem(owner.client().delete(invitesPath(orgId) + "/" + inviteId), 404, "invite_not_found");
		assertProblem(owner.client().post(invitesPath(orgId) + "/" + inviteId + "/resend", "{}"), 404,
			"invite_not_found");
		assertThat(owner.client().get(invitesPath(orgId)).body()).isEmpty();
	}

	@Test
	void invitesOfAnotherOrgAreNotReachable() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Account otherOwner = accounts.signUp();
		UUID otherOrg = accounts.createOrg(otherOwner);
		UUID inviteId = invite(owner, orgId, newEmail(), "MEMBER");

		assertProblem(otherOwner.client().delete(invitesPath(otherOrg) + "/" + inviteId), 404, "invite_not_found");
		assertProblem(otherOwner.client().post(invitesPath(otherOrg) + "/" + inviteId + "/resend", "{}"), 404,
			"invite_not_found");
	}

	@Test
	void invitingTheSameAddressAgainReplacesTheEarlierInvite() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		String email = newEmail();
		invite(owner, orgId, email, "MEMBER");
		String first = tokenOfLatestMail(email, 1);
		invite(owner, orgId, email, "ADMIN");
		String second = tokenOfLatestMail(email, 2);

		assertThat(owner.client().get(invitesPath(orgId)).body()).hasSize(1);
		assertProblem(anonymous().get("/api/v1/auth/accept-invite?token=" + first), 400, "invalid_token");
		assertThat(anonymous().post("/api/v1/auth/accept-invite", acceptBody(second, null, PASSWORD)).status())
			.isEqualTo(200);
		assertThat(jdbcTemplate.queryForObject("SELECT m.role FROM org_members m JOIN users u ON u.id = m.user_id "
			+ "WHERE u.email = ?", String.class, email)).isEqualTo("ADMIN");
	}

	@Test
	void projectGrantsMustBeValid() throws Exception {
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web");
		Account otherOwner = accounts.signUp();
		UUID otherOrg = accounts.createOrg(otherOwner);
		UUID foreignProject = createProject(otherOwner, otherOrg, "other");
		String grant = "{\"projectId\":\"" + projectId + "\",\"role\":\"VIEWER\"}";

		assertProblem(owner.client().post(invitesPath(orgId), inviteBody(newEmail(), "MEMBER",
			"[{\"projectId\":\"" + foreignProject + "\",\"role\":\"VIEWER\"}]")), 404, "project_not_found");
		assertProblem(owner.client().post(invitesPath(orgId), inviteBody(newEmail(), "MEMBER",
			"[" + grant + "," + grant + "]")), 400, "invalid_project_grants");
		assertProblem(owner.client().post(invitesPath(orgId), inviteBody(newEmail(), "ADMIN", "[" + grant + "]")),
			400, "invalid_project_grants");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM invites", Long.class)).isZero();
	}
}
