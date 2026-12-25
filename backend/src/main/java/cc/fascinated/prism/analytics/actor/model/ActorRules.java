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
 * @param streams the lifecycle streams, one per stream slug, used by {@link Mode#LIFECYCLE}
 * @param inactivitySeconds the idle gap that ends a session, used by {@link Mode#INACTIVITY}
 * @param activity the event names that count as activity; empty means every event counts
 * @param acquisition the first-touch dimensions, at most four
 * @param splits the acquisition dimensions a retention matrix may split or filter cohorts by; each must be declared in
 *               {@code acquisition}, and {@code null} or empty allows none
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ActorRules(int version, String kind, String label, Set<ApiKeyKind> keyKinds, Identity identity,
	Map<String, ValueFormat> required, String partition, Mode mode, List<Stream> streams, Integer inactivitySeconds,
	List<String> activity, List<Acquisition> acquisition, List<String> splits) {

	public boolean declaresAcquisition(String dimension) {
		return dimension != null && acquisition != null
			&& acquisition.stream().anyMatch((candidate) -> candidate.key().equals(dimension));
	}

	/**
	 * How an actor's sessions are bounded.
	 */
	public enum Mode {
		NONE,
		LIFECYCLE,
		INACTIVITY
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
	 * after a quit a reconnect on the same stream still continues the session.
	 *
	 * @param id the stream's slug, unique within its preset
	 * @param movesPartition whether the stream's events may move a session to another partition with the move event
	 * @param layers the reporting layers whose events the stream reads; an event must come from one of them
	 * @param join the event that opens a session
	 * @param heartbeat the event that keeps a session open
	 * @param quit the event that closes a session
	 * @param switchEvent the event that moves a session to another partition, or {@code null}; only with
	 *                    {@code movesPartition}
	 * @param graceSeconds the reconnect grace in seconds
	 * @param keys the property keys the stream reads from its events
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record Stream(String id, boolean movesPartition, List<String> layers, String join, String heartbeat,
		String quit, String switchEvent, int graceSeconds, StreamKeys keys) {
	}

	/**
	 * The property keys a lifecycle stream reads from its events. A {@code null} key is not read.
	 *
	 * @param partitionTo the key that names the partition a session joins or moves to
	 * @param partitionFrom the key that names the partition a session leaves or moves from
	 * @param maxNameLength the longest partition name in characters
	 * @param grace the key that carries the reconnect grace frozen into an entry event, in milliseconds
	 * @param maxGraceMillis the longest reconnect grace an event may carry, in milliseconds
	 * @param activity the keys of a backend activity report, or {@code null} when the stream has none
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record StreamKeys(String partitionTo, String partitionFrom, int maxNameLength, String grace,
		long maxGraceMillis, ActivityWindow activity) {
	}

	/**
	 * The keys of a backend activity report and the bound on its window.
	 *
	 * @param activeKey the key that holds the active duration in milliseconds
	 * @param windowKey the key that holds the covered window in milliseconds
	 * @param maxWindowMillis the longest window a report may cover, in milliseconds
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record ActivityWindow(String activeKey, String windowKey, long maxWindowMillis) {
	}

	/**
	 * A first-touch dimension recorded for an actor.
	 *
	 * @param key the property key
	 * @param format the scalar format of the value
	 * @param maxLength the longest accepted value in characters
	 * @param values the accepted values, exact match, present only with {@link ValueFormat#ENUM}
	 * @param event the event whose first occurrence sets the value, or {@code null} for the pack's first-activity event
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record Acquisition(String key, ValueFormat format, int maxLength, List<String> values, String event) {
	}
}
