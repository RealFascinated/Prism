package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.testcontainers.clickhouse.ClickHouseContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Starts a ClickHouse container and gives each test a freshly migrated schema, for tests of the session store that run
 * without the application.
 */
public abstract class SessionStoreTestBase {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	protected static Client client;
	protected SessionReader reader;

	@BeforeAll
	protected static void startContainer() {
		CLICKHOUSE.start();
		client = new Client.Builder()
			.addEndpoint(CLICKHOUSE.getHttpUrl())
			.setUsername(CLICKHOUSE.getUsername())
			.setPassword(CLICKHOUSE.getPassword())
			.setDefaultDatabase(CLICKHOUSE.getDatabaseName())
			.build();
	}

	@AfterAll
	protected static void stopContainer() {
		client.close();
		CLICKHOUSE.stop();
	}

	@BeforeEach
	protected void migrateFreshSchema() {
		for (GenericRecord table : client.queryAll("SELECT name FROM system.tables WHERE database = currentDatabase()")) {
			client.execute("DROP TABLE IF EXISTS " + table.getString(1)).join();
		}
		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
		reader = new SessionReader(client, new ObjectMapper());
	}

	/**
	 * Runs a publication for one actor against the stored versions and stores what it writes, the way the publication
	 * does at a revision.
	 *
	 * @param target where the versions are written
	 * @param replayed the actor's sessions at the revision
	 * @param newestStored the newest stored version of each session before the revision
	 * @return the versions that were written
	 */
	protected List<SessionRow> publish(SessionDiff.Target target, List<SessionInterval> replayed,
		List<SessionRow> newestStored) {
		List<SessionRow> writes = SessionDiff.diff(target, replayed, newestStored);
		SessionFixtures.insertStoredSessions(client, writes);
		return writes;
	}
}
