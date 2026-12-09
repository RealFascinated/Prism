package cc.fascinated.prism.ingest.validation;

import cc.fascinated.prism.ingest.dto.RejectedEvent;
import java.util.List;

public record ValidationResult(List<ValidatedEvent> accepted, List<RejectedEvent> rejected) {
}
