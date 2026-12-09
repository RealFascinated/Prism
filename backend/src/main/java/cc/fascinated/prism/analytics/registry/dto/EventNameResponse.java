package cc.fascinated.prism.analytics.registry.dto;

import java.time.Instant;

public record EventNameResponse(String name, Instant firstSeen, Instant lastSeen) {
}
