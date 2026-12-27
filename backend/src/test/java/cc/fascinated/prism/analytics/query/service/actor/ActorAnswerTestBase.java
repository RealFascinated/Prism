package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/**
 * Wires the services the actor answer tests read through, so each test class only builds the answer service it covers.
 * Every answer test reads at the same watermark, so the clock and the coverage resolver are built from it here.
 */
abstract class ActorAnswerTestBase extends IntegrationTestBase {

	protected static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");

	@Autowired
	protected ActorKindService actorKinds;

	@Autowired
	protected ActorSnapshotService snapshots;

	@Autowired
	protected ActorDayBackfillService backfill;

	@Autowired
	protected ActorActivityNames activityNames;

	@Autowired
	protected PackRegistry packs;

	@Autowired
	protected QueryRunner runner;

	@Autowired
	protected QueryProperties queryProperties;

	@Autowired
	protected IngestProperties ingestProperties;

	@Autowired
	protected ProjectRepository projects;

	@Autowired
	protected ObjectMapper mapper;

	@Autowired
	protected Client client;

	protected Clock watermarkClock() {
		return Clock.fixed(WATERMARK, ZoneOffset.UTC);
	}

	protected ActorAnswerCoverageResolver coverage() {
		return new ActorAnswerCoverageResolver(snapshots, backfill, ingestProperties, queryProperties, watermarkClock());
	}
}
