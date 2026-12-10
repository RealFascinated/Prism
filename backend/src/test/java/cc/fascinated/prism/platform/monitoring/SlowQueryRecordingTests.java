package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = { "prism.query.slow-threshold=0ms", "prism.metrics.publish-interval=1h" })
class SlowQueryRecordingTests extends IntegrationTestBase {

	private static final String TEMPLATE =
		"SELECT count() AS total FROM events WHERE project_id = {projectId:UUID} AND event_name = {eventName:String}";

	@Autowired
	private QueryRunner queryRunner;
	@Autowired
	private InternalMetricsPublisher publisher;
	@Autowired
	private InternalProjectProvisioner provisioner;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private Client clickHouse;

	@Test
	void aSlowQueryIsStoredInTheInternalProjectAsItsTemplateOnly() {
		provisioner.provision();
		UUID projectId = jdbcTemplate.queryForObject(
			"SELECT p.id FROM projects p JOIN orgs o ON o.id = p.org_id WHERE o.system", UUID.class);

		queryRunner.run(TEMPLATE, Map.of("projectId", projectId.toString(), "eventName", "secret-event-name"), Map.of());
		publisher.publish();

		List<GenericRecord> rows = clickHouse.queryAll("SELECT toString(properties.sql) AS sql, "
			+ "toString(properties.project_id) AS queried_project, toFloat64(value) AS duration FROM events "
			+ "WHERE project_id = '" + projectId + "' AND event_name = 'query_slow'");
		assertThat(rows).isNotEmpty();
		GenericRecord recorded = rows.stream().filter((row) -> row.getString("sql").equals(TEMPLATE)).findFirst()
			.orElseThrow();
		assertThat(recorded.getString("queried_project")).isEqualTo(projectId.toString());
		assertThat(recorded.getDouble("duration")).isGreaterThanOrEqualTo(0);
		assertThat(rows).extracting((row) -> row.getString("sql")).noneMatch((sql) -> sql.contains("secret-event-name"));
	}
}
