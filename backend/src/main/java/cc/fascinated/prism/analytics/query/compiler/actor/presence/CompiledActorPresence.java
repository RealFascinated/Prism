package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;

/**
 * A presence query bound to one snapshot. Only the status and the scan are decided here; the statements are built by
 * {@link ActorPresenceSql} from the scan.
 *
 * @param status the answer's status: {@code ok}, {@code building} or {@code over_budget}
 * @param scan   the day bounds and the snapshot the statements read, with {@code receiptUntil} set to the as-of instant
 */
public record CompiledActorPresence(String status, ActorScan scan) {

	/** Status of a query whose statements may run. */
	public static final String OK = "ok";
	/** Status of a kind whose history is still backfilling, so no partial count is answered. */
	public static final String BUILDING = "building";
	/** Status of a query whose retained scan is larger than the configured budget. */
	public static final String OVER_BUDGET = "over_budget";
}
