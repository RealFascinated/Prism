package cc.fascinated.prism.platform.mcp.dto;

import cc.fascinated.prism.analytics.actor.dto.ActorKindResponse;
import java.util.List;
import java.util.Map;

/**
 * The actor kinds of a project with the pack they come from and the metric names each family accepts.
 *
 * @param pack the project type whose pack declares the kinds
 * @param metricFamilies the metric names of each family, keyed by family name
 * @param kinds the enabled kinds with their published rules
 */
public record McpActorKinds(String pack, Map<String, List<String>> metricFamilies, List<ActorKindResponse> kinds) {
}
