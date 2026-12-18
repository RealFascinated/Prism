package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * The period of the same length before a query's range, answered by the same statement.
 *
 * @param from       start of the period (of its first bucket for a time series)
 * @param to         end of the period, exclusive (of its last bucket for a time series)
 * @param timestamps time series only: start of every bucket of the period, epoch seconds
 * @param series     time series only: the series, in the order of the response's {@code series}
 * @param rows       table only: the row, with the entries of the response's {@code columns}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QueryPreviousPeriod(
	@JsonProperty("from") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant from,
	@JsonProperty("to") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant to,
	@OptionalProperty @JsonProperty("timestamps") @Schema(description = "Time series only: start of every bucket, epoch seconds.") List<Long> timestamps,
	@OptionalProperty @JsonProperty("series") @Schema(description = "Time series only: the series in the order of the response's `series`.") List<QuerySeries> series,
	@OptionalProperty @JsonProperty("rows") @Schema(description = "Table only: one array per row, with the entries of the response's `columns`.") List<List<Object>> rows) {
}
