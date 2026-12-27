package cc.fascinated.prism.analytics.metadata.dto;

import cc.fascinated.prism.analytics.query.compiler.actor.segment.SegmentNode;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/**
 * A saved segment.
 *
 * @param id the segment's ID
 * @param name the name, unique within the project
 * @param revision the revision, which changes on every write
 * @param updatedAt when the segment last changed
 * @param predicate the condition every actor of the segment meets
 */
public record SegmentResponse(
	UUID id,
	String name,
	long revision,
	@JsonProperty("updated_at") Instant updatedAt,
	SegmentNode predicate) {
}
