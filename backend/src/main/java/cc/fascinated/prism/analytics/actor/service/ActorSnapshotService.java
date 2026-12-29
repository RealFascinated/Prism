package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.actor.engine.RoutedNames;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pins what a query over one actor kind reads. The kind row is read once and names the stored rows; a publication only
 * adds rows this read does not name, so the ClickHouse reads that follow see the same data however many run in between.
 */
@Service
public class ActorSnapshotService {

	private final ActorKindRepository actorKindRepository;
	private final ActorKindService actorKindService;

	public ActorSnapshotService(ActorKindRepository actorKindRepository, ActorKindService actorKindService) {
		this.actorKindRepository = actorKindRepository;
		this.actorKindService = actorKindService;
	}

	/**
	 * Reads the snapshot of one kind.
	 *
	 * @param projectId the project, from the authenticated session
	 * @param kind the actor kind
	 * @return the published rules, the stored rows to read and how far they reach
	 * @throws ApiException 404 {@code actor_kind_not_found} when the project has not enabled the kind
	 */
	@Transactional(readOnly = true)
	public ActorSnapshot snapshot(UUID projectId, String kind) {
		ActorKindRow row = actorKindRepository.findOfProject(projectId, kind).orElseThrow(
			() -> new ApiException(HttpStatus.NOT_FOUND, "actor_kind_not_found", "Actor kind not found"));
		ActorRules rules = actorKindService.readRules(row.getRules());
		ActorPins pins = new ActorPins(row.getBuild(), row.getGeneration(), row.getRecentGenerations(), row.getReadableFrom(),
			row.getPublishedRevision(), row.getVoidedRevisions(),
			row.getFloorDay() == null ? 0 : (int) row.getFloorDay().toEpochDay(), row.getIngestCursor(),
			RoutedNames.of(row.getRoutedNames(), row.getRoutedPartitions()));
		return new ActorSnapshot(rules, pins, coverage(row));
	}

	/**
	 * Reports the build and fence state of the kind's data.
	 */
	private static SessionCoverage coverage(ActorKindRow row) {
		return new SessionCoverage(row.isFenced(), row.getHistoryFrom(), row.getReceiptUntil(), row.getBuiltAt());
	}

	/**
	 * What one kind's snapshot holds.
	 *
	 * @param rules the published rules
	 * @param pins names the stored rows to read
	 * @param coverage how far the kind's data reaches
	 */
	public record ActorSnapshot(ActorRules rules, ActorPins pins, SessionCoverage coverage) {
	}

	/**
	 * How far the kind's data reaches.
	 *
	 * @param fenced whether maintenance has suspended reads of the kind
	 * @param historyFrom the first instant the kind's history covers, or {@code null} before the first build
	 * @param receiptUntil the instant the data covers up to, or {@code null} before the first build
	 * @param builtAt when the data was last built, or {@code null} before the first build
	 */
	public record SessionCoverage(boolean fenced, Instant historyFrom, Instant receiptUntil, Instant builtAt) {

		/**
		 * @return whether the first build has finished, so there is data to read
		 */
		public boolean isBuilt() {
			return this.builtAt != null && this.receiptUntil != null && this.historyFrom != null;
		}
	}
}
