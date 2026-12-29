package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.ingest.clickhouse.EncodedEvents;
import cc.fascinated.prism.analytics.ingest.clickhouse.EventWriter;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The events one ingest request wants stored, and the key that makes a retry of the request a replay.
 *
 * @param key the batch the events belong to
 * @param digest what the client sent under the key, equal for every retry; never 0
 * @param projectId the project
 * @param receivedAt when the server received the request
 * @param events the validated events, which the actor engine reads once they are stored
 * @param encoded the same events as rows
 */
public record IngestBatch(BatchKey key, long digest, UUID projectId, Instant receivedAt, List<ValidatedEvent> events,
	EncodedEvents encoded) {

	/**
	 * Encodes the events of a request.
	 *
	 * @param key the batch key
	 * @param digest what the client sent under the key
	 * @param projectId the project
	 * @param retentionDays the project's retention
	 * @param receivedAt when the server received the request
	 * @param events the validated events, never empty
	 * @return the batch
	 */
	public static IngestBatch of(BatchKey key, long digest, UUID projectId, int retentionDays, Instant receivedAt,
		List<ValidatedEvent> events) {
		return new IngestBatch(key, digest, projectId, receivedAt, List.copyOf(events),
			EventWriter.encode(projectId, retentionDays, receivedAt, events));
	}

	/**
	 * The bytes the batch holds in the queue.
	 *
	 * @return the encoded size
	 */
	public int bytes() {
		return encoded.rows().length();
	}
}
