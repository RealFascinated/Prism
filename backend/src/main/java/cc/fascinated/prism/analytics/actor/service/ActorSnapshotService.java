package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pins what a query over one actor kind reads. The kind row is read once, and the published revision it carries is the
 * only revision the query's session reads may use. Rows at or below that revision are never changed by a rebuild, so
 * the ClickHouse reads that follow see the same data however many publications run in between.
 */
@Service
public class ActorSnapshotService {

	private final ActorKindRepository actorKindRepository;
	private final ActorKindService actorKindService;
	private final SessionReader sessionReader;

	/**
	 * Creates the service.
	 *
	 * @param actorKindRepository reads the kind row
	 * @param actorKindService parses the published rules of the row
	 * @param sessionReader reads the carry-in at the pinned revision
	 */
	public ActorSnapshotService(ActorKindRepository actorKindRepository, ActorKindService actorKindService,
		SessionReader sessionReader) {
		this.actorKindRepository = actorKindRepository;
		this.actorKindService = actorKindService;
		this.sessionReader = sessionReader;
	}

	/**
	 * Reads the snapshot of one kind for a query window.
	 *
	 * @param projectId the project, from the authenticated session
	 * @param kind the actor kind
	 * @param from the window start (inclusive)
	 * @param to the window end (exclusive), after {@code from}
	 * @return the rules, progress, pinned revision, coverage of the window and carry-in
	 * @throws ApiException 404 {@code actor_kind_not_found} when the project has not enabled the kind
	 * @throws IllegalArgumentException when {@code to} is not after {@code from}
	 */
	@Transactional(readOnly = true)
	public ActorSnapshot snapshot(UUID projectId, String kind, Instant from, Instant to) {
		if (!from.isBefore(to)) {
			throw new IllegalArgumentException("the window end must be after its start");
		}
		ActorKindRow row = actorKindRepository.findOfProject(projectId, kind).orElseThrow(
			() -> new ApiException(HttpStatus.NOT_FOUND, "actor_kind_not_found", "Actor kind not found"));
		ActorRules rules = actorKindService.publishedRules(row);
		Instant carryInMaxEnd = sessionReader
			.carryInMaxEnd(projectId, kind, row.getPublishedRevision(), from.toEpochMilli()).orElse(null);
		return new ActorSnapshot(rules, row.getEpoch(), row.getRevision(), row.getPublishedRevision(),
			row.publishedRulesRevision(),
			coverage(row, from, to), carryInMaxEnd);
	}

	/**
	 * Makes a publication visible: advances the published revision and the coverage of the kind in one transaction. The
	 * guards are the ones the publication read, so a concurrent edit, fence, epoch change or other publication loses.
	 *
	 * @param advance the guards the publication read and the values it writes
	 * @return {@code true} when the kind advanced, {@code false} when a guard failed and nothing changed
	 */
	@Transactional
	public boolean advancePublication(Advance advance) {
		return actorKindRepository.advancePublication(advance.projectId(), advance.kind(), advance.epoch(),
			advance.revision(), advance.previousPublishedRevision(), advance.previousReceiptUntil(),
			advance.publishedRevision(), advance.receiptUntil(), advance.builtAt(), advance.historyFrom()) == 1;
	}

	/**
	 * Decides whether the kind's data covers a window. A kind that is unbuilt or fenced has no usable results, and a
	 * window reaching past the receipt watermark is not covered.
	 */
	private static SessionCoverage coverage(ActorKindRow row, Instant from, Instant to) {
		boolean built = row.getBuiltAt() != null && row.getReceiptUntil() != null && row.getHistoryFrom() != null;
		boolean usable = built && !row.isFenced() && !row.getHistoryFrom().isAfter(from)
			&& !to.isAfter(row.getReceiptUntil());
		return new SessionCoverage(usable, row.isFenced(), row.getHistoryFrom(), row.getReceiptUntil(), row.getBuiltAt());
	}

	/**
	 * What one kind's snapshot holds.
	 *
	 * @param rules the published rules
	 * @param epoch the kind's epoch
	 * @param revision the rules revision the kind is at, which may be ahead of the published one while an edit waits
	 * @param publishedRevision the revision readers pin for session reads
	 * @param publishedRulesRevision the rules revision readers pin for first-touch reads
	 * @param coverage how much of the window the kind's data covers
	 * @param carryInMaxEnd the latest end among the sessions visible at the pinned revision that began before the window,
	 *                      or {@code null} when none began before it
	 */
	public record ActorSnapshot(ActorRules rules, long epoch, long revision, long publishedRevision,
		long publishedRulesRevision,
		SessionCoverage coverage, Instant carryInMaxEnd) {
	}

	/**
	 * How the kind's data covers a window.
	 *
	 * @param usable whether the window is fully covered by built, unfenced data
	 * @param fenced whether maintenance has suspended reads of the kind
	 * @param historyFrom the first instant the kind's history covers, or {@code null} before the first build
	 * @param receiptUntil the exclusive receipt watermark the data covers up to, or {@code null} before the first build
	 * @param builtAt when the data was last built, or {@code null} before the first build
	 */
	public record SessionCoverage(boolean usable, boolean fenced, Instant historyFrom, Instant receiptUntil, Instant builtAt) {
	}

	/**
	 * The guards a publication read and the values it writes.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 * @param epoch the epoch the publication read
	 * @param revision the rules revision the publication read
	 * @param previousPublishedRevision the published revision the publication read
	 * @param previousReceiptUntil the receipt watermark the publication read, or {@code null} before the first build
	 * @param publishedRevision the revision the publication wrote
	 * @param receiptUntil the new receipt watermark
	 * @param builtAt the build time the publication froze
	 * @param historyFrom the first instant the kind's history covers, recorded only when none is recorded yet
	 */
	public record Advance(UUID projectId, String kind, long epoch, long revision, long previousPublishedRevision,
		Instant previousReceiptUntil, long publishedRevision, Instant receiptUntil, Instant builtAt,
		Instant historyFrom) {
	}
}
