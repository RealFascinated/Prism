package cc.fascinated.prism.analytics.query.dto.activity;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlayerActivityResponse(String status, Instant from, Instant to, boolean truncated,
	List<PlayerVisit> sessions, List<PlayerVisit> visits, List<PlaytimeHour> hours,
	@OptionalProperty PlayerStatistics statistics, List<PlayerEvent> events) {

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PlayerVisit(@JsonProperty("started_at") Instant startedAt, @JsonProperty("ended_at") Instant endedAt,
		@JsonProperty("connected_ms") long connectedMs, @OptionalProperty @JsonProperty("active_ms") Long activeMs,
		@OptionalProperty String server, String reason, boolean estimated, boolean incomplete) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PlaytimeHour(Instant start, @JsonProperty("connected_ms") long connectedMs,
		@OptionalProperty @JsonProperty("active_ms") Long activeMs) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PlayerStatistics(long deaths, long votes, long switches,
		@OptionalProperty @JsonProperty("ping_ms") Double pingMs,
		@OptionalProperty @JsonProperty("peak_ping_ms") Double peakPingMs,
		@OptionalProperty String country, @OptionalProperty String platform, @OptionalProperty String version,
		@OptionalProperty String brand, @OptionalProperty String host, @OptionalProperty String cause,
		@OptionalProperty String site, List<String> names,
		@JsonProperty("vote_days") List<String> voteDays) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PlayerEvent(Instant timestamp, String name, @OptionalProperty String server,
		@OptionalProperty String detail) {
	}
}
