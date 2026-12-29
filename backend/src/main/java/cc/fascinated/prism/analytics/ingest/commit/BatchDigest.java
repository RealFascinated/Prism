package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.ingest.parse.ParsedEvent;
import java.util.List;

/**
 * Tells a retry of a batch from other data sent under the same batch ID. It covers the name, timestamp and actor of every
 * event as the client sent them and nothing the server derives, so a late retry always has the same digest. Values and
 * properties are left out, so a reuse that changes only those passes for a retry.
 */
public final class BatchDigest {

	private static final long PRIME = 0x9E3779B97F4A7C15L;

	/**
	 * Digests the events of a request.
	 *
	 * @param events the events as the client sent them
	 * @return the digest, never 0
	 */
	public static long of(List<ParsedEvent> events) {
		long digest = events.size();
		for (ParsedEvent event : events) {
			digest = mix(digest, event.eventName());
			digest = mix(digest, event.timestamp());
			digest = mix(digest, event.actorId());
		}
		return digest == 0 ? 1 : digest;
	}

	private static long mix(long digest, Object field) {
		int hash = field instanceof String text ? text.hashCode() : 0;
		long mixed = (digest ^ hash) * PRIME;
		return mixed ^ (mixed >>> 32);
	}
}
