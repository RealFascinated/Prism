package cc.fascinated.prism.analytics.query.compiler.actor.source;

/** What {@link ActorRows#sessions} can tell of a session. */
public enum SessionFact {
	START("session_starts"),
	END("arrayMap(end -> least(end, {horizonMs:Int64}), session_ends)"),
	CONNECTED_MS("arrayMap((connected, end) -> connected - greatest(0, end - {horizonMs:Int64}), session_connected, session_ends)"),
	/** Adds 1 for a session whose start was not seen, 2 for one whose end is an estimate and 4 for one still open. */
	FLAGS("session_flags");

	private final String value;

	SessionFact(String value) {
		this.value = value;
	}

	String value() {
		return value;
	}
}
