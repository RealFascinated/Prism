package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import com.clickhouse.client.api.Client;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.ObjectMapper;

/**
 * Starts a ClickHouse container and gives each test a freshly migrated schema, for tests of the session store that run
 * without the application.
 */
public abstract class SessionStoreTestBase {

	protected static ClickHouseTestDatabase database;

	protected static Client client;
	protected SessionReader reader;

	@BeforeAll
	protected static void startContainer() {
		database = ClickHouseTestDatabase.shared();
		database.clear();
		client = database.client();
	}

	@BeforeEach
	protected void migrateFreshSchema() {
		database.clear();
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
