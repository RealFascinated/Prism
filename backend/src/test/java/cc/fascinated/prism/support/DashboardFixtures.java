package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Builds dashboard definition documents at the current schema version, so a schema bump does not touch every test.
 */
public final class DashboardFixtures {

	/**
	 * A definition at {@link DashboardMigrator#CURRENT_VERSION} with no variables, a one-minute refresh and a
	 * 24-hour range.
	 *
	 * @param panelsJson the JSON array of panels
	 * @return the definition JSON
	 */
	public static String definition(String panelsJson) {
		return definition("[]", panelsJson);
	}

	/**
	 * A definition at {@link DashboardMigrator#CURRENT_VERSION} with a one-minute refresh and a 24-hour range.
	 *
	 * @param variablesJson the JSON array of variables, or {@code []}
	 * @param panelsJson the JSON array of panels
	 * @return the definition JSON
	 */
	public static String definition(String variablesJson, String panelsJson) {
		return "{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},"
			+ "\"refresh\":\"1m\",\"variables\":" + variablesJson + ",\"panels\":" + panelsJson + "}";
	}

	public record Seed(Account owner, Account editor, Account viewer, Account outsider, UUID orgId, UUID projectId,
		String path) {
	}

	/**
	 * Creates the four accounts, the org and the project the dashboard endpoint tests share, with the editor and
	 * viewer memberships.
	 *
	 * @param accounts the fixtures used to create the accounts, org and memberships
	 * @param jdbcTemplate used to insert the project memberships
	 * @return the seeded accounts, ids and the project's dashboards path
	 */
	public static Seed seed(AccountFixtures accounts, JdbcTemplate jdbcTemplate) throws Exception {
		accounts.reset();
		Account owner = accounts.signUp();
		Account editor = accounts.signUp();
		Account viewer = accounts.signUp();
		Account outsider = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, editor, "MEMBER");
		accounts.addOrgMember(orgId, viewer, "MEMBER");
		UUID projectId = ProjectFixtures.createProject(owner, orgId, "web");
		ProjectFixtures.addProjectMember(jdbcTemplate, projectId, orgId, editor, "EDITOR");
		ProjectFixtures.addProjectMember(jdbcTemplate, projectId, orgId, viewer, "VIEWER");
		return new Seed(owner, editor, viewer, outsider, orgId, projectId,
			"/api/v1/projects/" + projectId + "/dashboards");
	}

	public static String body(String name, String definition) {
		return "{\"name\":\"" + name + "\",\"definition\":" + definition + "}";
	}

	public static String update(String name, String definition, int version) {
		return "{\"name\":\"" + name + "\",\"definition\":" + definition + ",\"version\":" + version + "}";
	}

	public static String create(Account actor, String dashboardPath, String name, String definition) throws Exception {
		Reply reply = actor.client().post(dashboardPath, body(name, definition));
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(201);
		return reply.body().get("id").asString();
	}
}
