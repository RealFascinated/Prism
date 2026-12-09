package cc.fascinated.prism.ingest.dto;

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
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") String batchId,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time") String sentAt,
	@Schema(description = "PUBLIC keys only; SECRET keys must use the Authorization header") String apiKey,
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
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String eventName,
		@Schema(format = "date-time") String timestamp,
		Double value,
		String actorId,
		@Schema(description = "Flat object: keys match [A-Za-z_][A-Za-z0-9_]*, values are string, number or boolean")
		java.util.Map<String, Object> properties) {
	}
}
