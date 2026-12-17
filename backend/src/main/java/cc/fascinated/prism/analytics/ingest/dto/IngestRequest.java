package cc.fascinated.prism.analytics.ingest.dto;

import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Documentation model of the ingest request body. The endpoint parses the body itself (it may be gzipped and the
 * key may live in it), so this type only feeds the OpenAPI spec.
 *
 * @param batchId client-generated UUID v4 or v7, reused verbatim on retries
 * @param sentAt  RFC 3339 client send time, used for clock-skew correction
 * @param apiKey  PUBLIC keys only: the key, for transports that cannot set headers
 * @param events  the events of the batch; a batch needs at least one event or metric point, at most 500 items together
 * @param metrics the metric points of the batch
 */
public record IngestRequest(
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") @JsonProperty("batch_id") String batchId,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time") @JsonProperty("sent_at") String sentAt,
	@OptionalProperty @Schema(description = "Only for PUBLIC keys. SECRET keys go in the Authorization header.") @JsonProperty("api_key") String apiKey,
	@OptionalProperty @Schema(maxLength = 500) List<IngestEvent> events,
	@OptionalProperty @Schema(maxLength = 500) List<IngestMetric> metrics) {

	/**
	 * Documentation model of a single event. An actor pair is sent as both fields or neither.
	 *
	 * @param eventName  event name, at most 128 characters
	 * @param timestamp  RFC 3339 client time; defaults to the received time
	 * @param value      optional numeric value
	 * @param actorKind  kind of the actor, one the project has enabled; sent with {@code actorId}
	 * @param actorId    the actor's identifier within its kind, at most 1024 characters, case-sensitive
	 * @param properties optional flat object of string, number and boolean values
	 * @param clientIp   the player's address on a network.join from a SECRET key; read at ingest, never stored or returned
	 */
	public record IngestEvent(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @JsonProperty("event_name") String eventName,
		@OptionalProperty @Schema(format = "date-time") String timestamp,
		@OptionalProperty Double value,
		@OptionalProperty @Schema(example = "actor", maxLength = 32, pattern = "^[a-z][a-z0-9_]{0,31}$")
		@JsonProperty("actor_kind") String actorKind,
		@OptionalProperty @Schema(example = "7f3c2a1e-9b4d-4c8a-8e5f-1a2b3c4d5e6f", maxLength = 1024)
		@JsonProperty("actor_id") String actorId,
		@OptionalProperty @Schema(description = "Flat object of string, number or boolean values. Keys: letters, digits, underscores; no leading digit.")
		java.util.Map<String, Object> properties,
		@OptionalProperty @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, description = "Player address, for a transient network.join from a SECRET key only. Write-only: never stored or returned.")
		@JsonProperty(value = "client_ip", access = JsonProperty.Access.WRITE_ONLY) String clientIp) {
	}

	/**
	 * Documentation model of a single metric point: one window of one series.
	 *
	 * @param name      metric name, at most 128 characters
	 * @param labels    up to 16 string labels; keys at most 128 characters, values at most 256
	 * @param start     window start in epoch milliseconds
	 * @param end       window end in epoch milliseconds; after {@code start}, at most one hour later
	 * @param value     counter: the non-negative increase over the window; gauge: the last value; not used by histograms
	 * @param histogram the observations of the window; required for histograms
	 */
	public record IngestMetric(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^[A-Za-z_][A-Za-z0-9_.]*$") String name,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) MetricKind kind,
		@OptionalProperty @Schema(description = "Keys: letters, digits, underscores; no leading digit and no leading double underscore.")
		java.util.Map<String, String> labels,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64") long start,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64") long end,
		@OptionalProperty Double value,
		@OptionalProperty IngestHistogram histogram) {
	}

	public enum MetricKind {
		@JsonProperty("counter") COUNTER,
		@JsonProperty("gauge") GAUGE,
		@JsonProperty("histogram") HISTOGRAM
	}

	/**
	 * Documentation model of the observations of one histogram window. Bucket {@code idx} holds the values in
	 * {@code (1.02^(idx-1), 1.02^idx]}; {@code zero} counts the values that are zero or negative.
	 *
	 * @param count   observations in the window; equals {@code zero} plus the sum of the bucket counts
	 * @param sum     sum of the observations
	 * @param min     smallest observation
	 * @param max     largest observation
	 * @param zero    observations that are zero or negative
	 * @param buckets observation count per bucket index, at most 512 buckets
	 */
	public record IngestHistogram(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long count,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double sum,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double min,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double max,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long zero,
		@OptionalProperty @Schema(description = "Bucket index (a 32-bit integer as a string) to observation count.")
		java.util.Map<String, Long> buckets) {
	}
}
