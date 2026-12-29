package cc.fascinated.prism.analytics.actor.engine;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.Builder;

/**
 * What is committed for one actor kind.
 *
 * @param projectId         the project
 * @param kind              the actor kind
 * @param epoch             changes whenever the project is fenced or opened, so nothing prepared before still counts
 * @param fenced            whether nothing may be published
 * @param projectType       the type of the project
 * @param retentionDays     how many days are kept
 * @param rulesRevision     the revision of the published rules
 * @param editPending       whether other rules wait for a rebuild
 * @param build             the replay everything stored of the kind comes from, 0 before the first one
 * @param generation        the documents a reader starts from
 * @param recentGenerations the changed documents that belong to them, the last one taking new changes; more than one
 *                          while the earlier ones are being merged into the documents
 * @param jobGeneration     the generation a running rebuild or compaction writes, null without one
 * @param publishedRevision the newest revision readers see
 * @param readableFrom      the oldest revision that can still be read
 * @param floorDay          the oldest day that is kept, in days since the epoch
 * @param documentsFloorDay the oldest day that was kept when the generation was written, so what it holds from before
 *                          the floor day of now
 * @param ingestCursor      the last ingest group the published revision contains
 * @param watermarkMs       the instant the published sessions are closed at, in epoch milliseconds, 0 before the first build
 * @param historyFromMs     the start of the history the kind promises, 0 before the first build
 * @param voidedRevisions   attempts that may have left rows without being published
 * @param routedNames       the names that were routed to partitions when the kind was built
 */
@Builder(toBuilder = true)
public record KindHead(UUID projectId, String kind, long epoch, boolean fenced, String projectType, int retentionDays,
	long rulesRevision, boolean editPending, long build, long generation, List<Long> recentGenerations,
	Long jobGeneration, long publishedRevision, long readableFrom, int floorDay, int documentsFloorDay, long ingestCursor,
	long watermarkMs, long historyFromMs, List<Long> voidedRevisions, RoutedNames routedNames) {

	/**
	 * Names an actor kind.
	 *
	 * @param projectId the project
	 * @param kind      the actor kind
	 */
	public record KindKey(UUID projectId, String kind) {
	}

	KindKey key() {
		return new KindKey(projectId, kind);
	}

	boolean isBuilt() {
		return build != 0;
	}

	/**
	 * @return the rows that make up the published state
	 */
	ActorPins pins() {
		return new ActorPins(build, generation, recentGenerations, readableFrom, publishedRevision, voidedRevisions,
			floorDay, ingestCursor, routedNames);
	}

	/**
	 * @return the generation changed documents are published under
	 */
	long recentGeneration() {
		return recentGenerations.getLast();
	}

	/**
	 * Takes a revision that may have left rows behind out of every answer.
	 *
	 * @param revision the revision
	 * @return the head past that revision
	 */
	KindHead voidingRevision(long revision) {
		return toBuilder().publishedRevision(Math.max(publishedRevision, revision))
			.voidedRevisions(Stream.concat(voidedRevisions.stream(), Stream.of(revision)).toList()).build();
	}
}
