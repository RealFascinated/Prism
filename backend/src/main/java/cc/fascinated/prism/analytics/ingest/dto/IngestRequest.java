package cc.fascinated.prism.analytics.ingest.dto;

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
 * @param events  the events of the batch
 */
public record IngestRequest(
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") @JsonProperty("batch_id") String batchId,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time") @JsonProperty("sent_at") String sentAt,
	@Schema(description = "Only for PUBLIC keys. SECRET keys go in the Authorization header.") @JsonProperty("api_key") String apiKey,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 500) List<IngestEvent> events) {

	/**
	 * Documentation model of a single event.
	 *
	 * @param eventName  event name, at most 128 characters
	 * @param timestamp  RFC 3339 client time; defaults to the received time
	 * @param value      optional numeric value
	 * @param actorId    optional user/device/service identifier
	 * @param properties optional flat object of string, number and boolean values
	 */
	public record IngestEvent(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @JsonProperty("event_name") String eventName,
		@Schema(format = "date-time") String timestamp,
		Double value,
		@JsonProperty("actor_id") String actorId,
		@Schema(description = "Flat object of string, number or boolean values. Keys: letters, digits, underscores; no leading digit.")
		java.util.Map<String, Object> properties) {
	}
}
