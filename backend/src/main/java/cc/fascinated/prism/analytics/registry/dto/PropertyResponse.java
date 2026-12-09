package cc.fascinated.prism.analytics.registry.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

public record PropertyResponse(String eventName, String key,
	@Schema(description = "string, number, boolean, array or the raw type; several when senders mix types") List<String> types,
	Instant firstSeen, Instant lastSeen) {
}
