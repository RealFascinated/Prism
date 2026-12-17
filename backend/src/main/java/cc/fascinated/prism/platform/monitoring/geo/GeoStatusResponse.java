package cc.fascinated.prism.platform.monitoring.geo;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.common.geo.GeoAvailability;
import java.time.Instant;

/**
 * The geography status shown to administrators. It never includes the license key.
 *
 * @param enabled     whether geography is turned on
 * @param availability whether countries can be resolved, and why not
 * @param edition     the database edition, or {@code null} when no database is loaded
 * @param buildDate   build date of the loaded database, or {@code null} when none is loaded
 * @param lastRefresh when the database was last refreshed on this instance, or {@code null}
 * @param lastError   sanitized reason the last refresh failed, or {@code null}
 */
public record GeoStatusResponse(boolean enabled, GeoAvailability availability, @OptionalProperty String edition, @OptionalProperty Instant buildDate,
	@OptionalProperty Instant lastRefresh, @OptionalProperty String lastError) {
}
