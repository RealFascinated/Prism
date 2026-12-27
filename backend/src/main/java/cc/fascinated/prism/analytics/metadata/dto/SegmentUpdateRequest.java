package cc.fascinated.prism.analytics.metadata.dto;

import cc.fascinated.prism.analytics.query.compiler.actor.segment.SegmentNode;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Changes a segment's name and predicate.
 *
 * @param expectedRevision the revision the segment had when it was read
 * @param name the new name, unique within the project
 * @param predicate the new condition
 */
public record SegmentUpdateRequest(
	@JsonProperty("expected_revision") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long expectedRevision,
	@Schema(example = "Returning players") @NotBlank @Size(max = 64) String name,
	@NotNull SegmentNode predicate) {
}
