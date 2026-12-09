package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.ingest.dto.RejectedEvent;
import java.util.List;

public record ValidationResult(List<ValidatedEvent> accepted, List<RejectedEvent> rejected) {
}
