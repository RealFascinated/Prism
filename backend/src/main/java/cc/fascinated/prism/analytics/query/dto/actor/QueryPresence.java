package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceMeasure;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Presence options of an {@code actors} query. They exist on the query endpoint only: dashboards cannot save them.
 *
 * @param measure               the measure to answer
 * @param asOf                  the instant to answer at, which may only narrow the snapshot to an instant it covers
 * @param snapshotRevision      the revision a previous presence answer reported, so every panel of one page reads the same data
 * @param groupBy               {@code server} for one series per server; only for {@code presence_series}
 * @param membership            {@code retained} or {@code window}; {@code window} limits an acquisition breakdown to actors active in the range
 * @param limit                 how many acquisition groups to list before the remainder
 */
public record QueryPresence(
	@JsonProperty("measure") @Schema(implementation = PresenceMeasure.class, requiredMode = Schema.RequiredMode.REQUIRED,
		description = "The measure to answer.") String measure,
	@OptionalProperty @JsonProperty("as_of") @Schema(format = "date-time",
		description = "Answer as of this instant. It must fall inside the covered history and no later than the latest covered instant.") String asOf,
	@OptionalProperty @JsonProperty("snapshot_revision") @Schema(description = "The `snapshot_revision` of an earlier presence answer. If the data has changed since, the request fails with `presence_snapshot_moved`; reload every panel of the page.") Long snapshotRevision,
	@OptionalProperty @JsonProperty("group_by") @Schema(description = "`server` returns one `presence_series` per server. Not allowed with a partition filter.") String groupBy,
	@OptionalProperty @JsonProperty("membership") @Schema(description = "`retained` (default) counts every retained actor of the scope. `window` counts only actors active in the requested range, for `acquisition_breakdown`.") String membership,
	@OptionalProperty @JsonProperty("limit") @Schema(description = "`acquisition_breakdown` only: how many groups to list, 1 to the group limit. Defaults to 10.") Integer limit) {
}
