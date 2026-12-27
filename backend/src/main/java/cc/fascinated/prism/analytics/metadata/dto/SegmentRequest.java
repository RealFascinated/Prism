package cc.fascinated.prism.analytics.metadata.dto;

import cc.fascinated.prism.analytics.query.compiler.actor.segment.SegmentNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Creates a segment.
 *
 * @param name the name, unique within the project
 * @param predicate the condition every actor of the segment meets
 */
public record SegmentRequest(
	@Schema(example = "Returning players") @NotBlank @Size(max = 64) String name,
	@NotNull SegmentNode predicate) {
}
