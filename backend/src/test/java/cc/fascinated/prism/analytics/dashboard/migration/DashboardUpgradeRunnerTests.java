package cc.fascinated.prism.analytics.dashboard.migration;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DashboardUpgradeRunnerTests extends IntegrationTestBase {

	private static final String VERSION_ONE = "{\"schema_version\":1,\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},"
		+ "\"panels\":[{\"id\":\"p1\",\"title\":\"Players\",\"type\":\"table\","
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},\"query\":{\"event_name\":\"join\",\"aggregation\":\"count\"},"
		+ "\"display\":{\"columns\":{\"count\":{\"unit\":\"%\"},\"other\":{\"unit\":\"min\",\"scale\":0.5}}}},"
		+ "{\"id\":\"p2\",\"title\":\"Joins\",\"type\":\"stat\",\"grid\":{\"x\":12,\"y\":0,\"w\":6,\"h\":4},"
		+ "\"query\":{\"event_name\":\"join\",\"aggregation\":\"count\"}}]}";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private DashboardUpgradeRunner runner;
	@Autowired
	private DashboardDefinitionValidator validator;
	@Autowired
	private JsonMapper jsonMapper;

	@Test
	void upgradesOutdatedRowsOnceAndBumpsTheirVersion() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = UUID.fromString(owner.client()
			.post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}").body().get("id")
			.asString());
		UUID dashboardId = UUID.randomUUID();
		jdbcTemplate.update("""
			INSERT INTO dashboards (id, project_id, name, definition, definition_version, version, created_at, updated_at)
			VALUES (?, ?, 'Old', ?::jsonb, 1, 3, now(), now())""", dashboardId, projectId, VERSION_ONE);

		assertThat(runner.upgradeAll()).isEqualTo(1);

		Map<String, Object> row = jdbcTemplate.queryForMap(
			"SELECT definition::text AS definition, definition_version, version FROM dashboards WHERE id = ?",
			dashboardId);
		JsonNode definition = jsonMapper.readTree((String) row.get("definition"));
		assertThat(row.get("definition_version")).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(row.get("version")).isEqualTo(4);
		assertThat(definition.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(definition.path("panels").get(0).path("display").path("columns").toString())
			.isEqualTo("{\"count\":{\"format\":\"percent\"},\"other\":{}}");
		assertThat(definition.path("panels").get(1).path("display").toString()).isEqualTo("{\"format\":\"number\",\"reduce\":\"sum\"}");
		assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
			.getSchema(validator.schema()).validate(definition)).isEmpty();

		assertThat(runner.upgradeAll()).isZero();
		assertThat(jdbcTemplate.queryForObject("SELECT version FROM dashboards WHERE id = ?", Integer.class,
			dashboardId)).isEqualTo(4);
	}

	@Test
	void skipsADashboardThatCannotBeUpgradedAndStillUpgradesTheRest() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = UUID.fromString(owner.client()
			.post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}").body().get("id")
			.asString());
		UUID brokenId = UUID.randomUUID();
		UUID goodId = UUID.randomUUID();
		String insert = """
			INSERT INTO dashboards (id, project_id, name, definition, definition_version, version, created_at, updated_at)
			VALUES (?, ?, ?, ?::jsonb, 1, 1, now(), now())""";
		jdbcTemplate.update(insert, brokenId, projectId, "Broken", "[1,2]");
		jdbcTemplate.update(insert, goodId, projectId, "Good", VERSION_ONE);

		assertThat(runner.upgradeAll()).isEqualTo(1);

		assertThat(jdbcTemplate.queryForObject("SELECT definition_version FROM dashboards WHERE id = ?", Integer.class,
			brokenId)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT definition_version FROM dashboards WHERE id = ?", Integer.class,
			goodId)).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void upgradesStoredRevisionsToTheCurrentVersion() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		Account owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = UUID.fromString(owner.client()
			.post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}").body().get("id")
			.asString());
		UUID dashboardId = UUID.randomUUID();
		jdbcTemplate.update("""
			INSERT INTO dashboards (id, project_id, name, definition, definition_version, version, created_at, updated_at)
			VALUES (?, ?, 'Old', ?::jsonb, 1, 1, now(), now())""", dashboardId, projectId, VERSION_ONE);
		jdbcTemplate.update("""
			INSERT INTO dashboard_revisions (dashboard_id, revision_number, name, definition, definition_version)
			VALUES (?, 1, 'Old', ?::jsonb, 1)""", dashboardId, VERSION_ONE);

		assertThat(runner.upgradeAll()).isEqualTo(2);

		Map<String, Object> row = jdbcTemplate.queryForMap(
			"SELECT definition::text AS definition, definition_version FROM dashboard_revisions WHERE dashboard_id = ?",
			dashboardId);
		JsonNode definition = jsonMapper.readTree((String) row.get("definition"));
		assertThat(row.get("definition_version")).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(definition.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
			.getSchema(validator.schema()).validate(definition)).isEmpty();
		assertThat(runner.upgradeAll()).isZero();
	}
}
