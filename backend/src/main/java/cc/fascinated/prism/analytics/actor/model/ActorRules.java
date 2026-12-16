package cc.fascinated.prism.analytics.actor.model;

import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Version 1 of an actor preset: how a pack's events identify one kind of actor, the context they must carry, how the
 * actor's sessions are bounded and which first-touch dimensions it records. Stored as JSON in a project pack and
 * validated before use; unknown fields are rejected.
 *
 * @param version the rules version, which must be 1
 * @param kind the kind name, unique within its pack
 * @param label the display name of the kind
 * @param keyKinds the API key kinds whose events may carry this kind's activity
 * @param identity the property that identifies one actor
 * @param required the context keys every activity event carries, with their formats
 * @param partition the single context key that splits an actor's sessions, or {@code null}
 * @param mode how sessions are bounded
 * @param streams the lifecycle streams, one per stream ID, used by {@link Mode#LIFECYCLE}
 * @param inactivitySeconds the idle gap that ends a session, used by {@link Mode#INACTIVITY}
 * @param activity the event names that count as activity; empty means every event counts
 * @param acquisition the first-touch dimensions, at most four
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ActorRules(int version, String kind, String label, Set<ApiKeyKind> keyKinds, Identity identity,
	Map<String, ValueFormat> required, String partition, Mode mode, List<Stream> streams, Integer inactivitySeconds,
	List<String> activity, List<Acquisition> acquisition) {

	/**
	 * How an actor's sessions are bounded.
	 */
	public enum Mode {
		NONE,
		LIFECYCLE,
		INACTIVITY
	}

	/**
	 * The lifecycle stream an event belongs to.
	 */
	public enum StreamId {
		BACKEND,
		NETWORK
	}

	/**
	 * @param field the property that holds the actor's identity
	 * @param format the format the identity must have
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record Identity(String field, ValueFormat format) {
	}

	/**
	 * A lifecycle stream. A join opens a session, a quit closes it, and heartbeats keep it open. The grace is how long
	 * after a quit a rejoin on the same stream still continues the session.
	 *
	 * @param id the stream this lifecycle belongs to
	 * @param join the event that opens a session
	 * @param heartbeat the event that keeps a session open
	 * @param quit the event that closes a session
	 * @param switchEvent the event that moves a network session to another server, or {@code null}
	 * @param graceSeconds the rejoin grace in seconds
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record Stream(StreamId id, String join, String heartbeat, String quit, String switchEvent,
		int graceSeconds) {
	}

	/**
	 * A first-touch dimension recorded for an actor.
	 *
	 * @param key the property key
	 * @param format the scalar format of the value
	 * @param maxLength the longest accepted value in characters
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record Acquisition(String key, ValueFormat format, int maxLength) {
	}
}
