package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What the actor data behind an {@code actors} query can answer. It is result metadata only: values are never filled in
 * from it.
 *
 * @param historyFrom      the first instant the kind's history covers, or null before the first build
 * @param receiptUntil     the exclusive receipt watermark the results cover up to, or null before the first build
 * @param builtAt          when the kind's data was last built, or null before the first build
 * @param settledThrough   the last UTC day whose values are final at the watermark, or null before the first build
 * @param provisionalFrom  the first UTC day whose values may still change, or null before the first build
 * @param revision         the published revision the results were read at
 * @param status           {@code building} while the history is incomplete, {@code partial} when the window starts before the
 *                         retained history, otherwise {@code ready}
 * @param gaps             the days of the window before the retained history, as half-open ranges
 * @param estimatedSessions closed sessions whose end is estimated; session metrics only
 * @param incompleteSessions sessions still missing data; session metrics only
 * @param censoredSessions sessions that began before the retained history and are left out of session counts; session metrics only
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActorCoverageResponse(
	@OptionalProperty @JsonProperty("history_from") @Schema(description = "First instant of the retained history, null before the first build.") Instant historyFrom,
	@OptionalProperty @JsonProperty("receipt_until") @Schema(description = "Exclusive watermark the results cover up to, null before the first build.") Instant receiptUntil,
	@OptionalProperty @JsonProperty("built_at") @Schema(description = "When the data was last built, null before the first build.") Instant builtAt,
	@OptionalProperty @JsonProperty("settled_through") @Schema(description = "Last UTC day whose values are final.") LocalDate settledThrough,
	@OptionalProperty @JsonProperty("provisional_from") @Schema(description = "First UTC day whose values may still change.") LocalDate provisionalFrom,
	@JsonProperty("revision") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Published revision the results were read at.") long revision,
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"building", "partial", "ready"}, description = "`building` while the history is incomplete, `partial` when the window starts before the retained history, otherwise `ready`.") String status,
	@JsonProperty("gaps") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Window days before the retained history.") List<ActorCoverageGap> gaps,
	@OptionalProperty @JsonProperty("estimated_sessions") @Schema(description = "Closed sessions whose end is estimated. Session metrics only.") Long estimatedSessions,
	@OptionalProperty @JsonProperty("incomplete_sessions") @Schema(description = "Sessions still missing data. Session metrics only.") Long incompleteSessions,
	@OptionalProperty @JsonProperty("censored_sessions") @Schema(description = "Sessions that began before the retained history, so their start is unknown and they are left out of the counts. Session metrics only.") Long censoredSessions) {

	/**
	 * Adds what a session answer reports about its sessions.
	 *
	 * @param estimated  closed sessions whose end is estimated
	 * @param incomplete sessions still missing data
	 * @param censored   sessions that began before the retained history
	 * @return the coverage with the three counts
	 */
	public ActorCoverageResponse withSessions(long estimated, long incomplete, long censored) {
		return new ActorCoverageResponse(this.historyFrom, this.receiptUntil, this.builtAt, this.settledThrough,
			this.provisionalFrom, this.revision, this.status, this.gaps, estimated, incomplete, censored);
	}

	/**
	 * A run of window days before the retained history.
	 *
	 * @param from the first missing day, inclusive
	 * @param to   the day after the last missing day, exclusive
	 */
	public record ActorCoverageGap(
		@JsonProperty("from") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate from,
		@JsonProperty("to") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate to) {
	}
}
