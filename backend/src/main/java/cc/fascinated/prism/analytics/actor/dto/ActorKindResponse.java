package cc.fascinated.prism.analytics.actor.dto;

import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record ActorKindResponse(
	String kind,
	String label,
	long revision,
	@Schema(description = "Whether a newer revision is waiting to be rebuilt; the rules below are still the published ones")
	boolean pending,
	@OptionalProperty @Schema(description = "Data is covered up to this time; null until the kind has been built")
	Instant receiptUntil,
	ActorRules rules) {

	public static ActorKindResponse of(ActorKindRow row, ActorRules rules) {
		return new ActorKindResponse(row.getKind(), rules.label(), row.getRevision(), row.getPendingRules() != null,
			row.getReceiptUntil(), rules);
	}
}
