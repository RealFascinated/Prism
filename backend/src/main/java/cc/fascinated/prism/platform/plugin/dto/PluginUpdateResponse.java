package cc.fascinated.prism.platform.plugin.dto;

import java.time.Instant;

public record PluginUpdateResponse(String version, Instant releasedAt, PluginPlatforms platforms) {
}
