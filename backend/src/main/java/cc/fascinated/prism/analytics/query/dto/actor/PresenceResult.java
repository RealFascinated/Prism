package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The answer to a presence query. Unavailable values are null, never zero: a building or over-budget answer carries
 * its status and the snapshot it would have read, and no measure.
 *
 * @param measure               the measure answered
 * @param status                {@code ok}, {@code building} while the history is incomplete, or {@code over_budget} when the
 *                              retained scan is larger than the configured budget
 * @param quality               {@code fresh}, {@code stale} when the answer is older than 150 seconds, or {@code partial}
 *                              when the window starts before the retained history
 * @param asOf                  the instant the answer is current at
 * @param builtAt               when the data was last built
 * @param historyFrom           the first instant the retained history covers
 * @param receiptUntil         the latest instant the snapshot covers
 * @param snapshotRevision     the revision the answer read; pass it back as {@code snapshot_revision} on related requests
 * @param stale                whether {@code as_of} is more than 150 seconds behind now
 * @param retainedReach        {@code retained_reach}: distinct actors active in the range
 * @param firstObservedCount   {@code first_observed_count}: actors whose first retained observation falls in the range
 * @param timestamps           {@code presence_series}: start of every bucket, epoch milliseconds
 * @param series               {@code presence_series}: one entry per server with {@code group_by}, otherwise one entry
 * @param truncated            {@code presence_series}: whether servers were left out
 * @param totalGroups          {@code presence_series}: how many servers there were before the cap
 * @param acquisition          {@code acquisition_breakdown}: the grouped counts
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PresenceResult(
	@JsonProperty("measure") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String measure,
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
	@OptionalProperty @JsonProperty("quality") String quality,
	@OptionalProperty @JsonProperty("as_of") Instant asOf,
	@OptionalProperty @JsonProperty("built_at") Instant builtAt,
	@OptionalProperty @JsonProperty("history_from") Instant historyFrom,
	@OptionalProperty @JsonProperty("receipt_until") Instant receiptUntil,
	@OptionalProperty @JsonProperty("snapshot_revision") Long snapshotRevision,
	@OptionalProperty @JsonProperty("stale") Boolean stale,
	@OptionalProperty @JsonProperty("retained_reach") Long retainedReach,
	@OptionalProperty @JsonProperty("first_observed_count") Long firstObservedCount,
	@OptionalProperty @JsonProperty("timestamps") List<Long> timestamps,
	@OptionalProperty @JsonProperty("series") List<Series> series,
	@OptionalProperty @JsonProperty("truncated") Boolean truncated,
	@OptionalProperty @JsonProperty("total_groups") Long totalGroups,
	@OptionalProperty @JsonProperty("acquisition") Acquisition acquisition) {

	/**
	 * One presence series. {@code ccu} and {@code pcu} have one entry per bucket; an uncovered bucket is null.
	 *
	 * @param group    the server of a {@code group_by} series, or null for the network
	 * @param current  actors present at the last covered millisecond before {@code as_of}
	 * @param ccu      actors present at the start of each bucket
	 * @param pcu      the highest number of actors present at once inside each bucket
	 * @param peakAt   earliest epoch millisecond at which each bucket's peak was reached; null for a zero peak
	 * @param peak     highest number present inside the requested range
	 * @param peakTime earliest epoch millisecond at which {@code peak} was reached; null for a zero peak
	 */
	public record Series(
		@OptionalProperty @JsonProperty("group") Map<String, String> group,
		@JsonProperty("current") Long current,
		@JsonProperty("ccu") @ArraySchema(schema = @Schema(nullable = true)) List<Long> ccu,
		@JsonProperty("pcu") @ArraySchema(schema = @Schema(nullable = true)) List<Long> pcu,
		@OptionalProperty @JsonProperty("peak_at") @ArraySchema(schema = @Schema(nullable = true)) List<Long> peakAt,
		@JsonProperty("peak") Long peak,
		@OptionalProperty @JsonProperty("peak_time") @Schema(nullable = true) Long peakTime) {
	}

	/**
	 * The grouped counts of an acquisition breakdown.
	 *
	 * @param total      actors in the scoped set, including the incomplete ones
	 * @param incomplete actors with an entry whose first-touch state has not arrived yet
	 * @param groups     the largest groups, by count
	 * @param remainder  actors in the other groups, so the groups and the remainder add up to the total minus incomplete
	 */
	@Schema(name = "PresenceAcquisition")
	public record Acquisition(
		@JsonProperty("total") long total,
		@JsonProperty("incomplete") long incomplete,
		@JsonProperty("groups") List<Group> groups,
		@JsonProperty("remainder") long remainder) {
	}

	/**
	 * One acquisition group.
	 *
	 * @param value the first-touch value, or null for actors with no value for the dimension
	 * @param count actors in the group
	 */
	@Schema(name = "PresenceResultGroup")
	public record Group(
		@OptionalProperty @JsonProperty("value") @Schema(description = "The first-touch value. Null for actors with no value.") String value,
		@JsonProperty("count") long count) {
	}
}
