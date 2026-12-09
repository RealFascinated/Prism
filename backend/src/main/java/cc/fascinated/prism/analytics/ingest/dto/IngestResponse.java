package cc.fascinated.prism.analytics.ingest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record IngestResponse(
	@JsonProperty("accepted") int accepted,
	@JsonProperty("rejected") List<RejectedEvent> rejected) {
}
