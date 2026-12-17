package cc.fascinated.prism.platform.monitoring.geo;

import cc.fascinated.prism.common.geo.CountryDatabase;
import cc.fascinated.prism.common.geo.GeoProperties;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reports whether the country database is loaded and when it was last refreshed. Administrators only.
 */
@RestController
public class GeoStatusController {

	private final GeoProperties properties;
	private final CountryDatabase database;

	public GeoStatusController(GeoProperties properties, CountryDatabase database) {
		this.properties = properties;
		this.database = database;
	}

	@Operation(summary = "Get the geography status", description = "Administrators only")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "403")
	@GetMapping("/api/v1/admin/geo")
	public GeoStatusResponse status(@CurrentUser AuthenticatedUser currentUser) {
		currentUser.requireAdmin();
		boolean loaded = database.buildDate().isPresent();
		return new GeoStatusResponse(properties.enabled(), database.availability(),
			loaded ? CountryDatabase.EDITION : null, database.buildDate().orElse(null),
			database.lastRefresh().orElse(null), database.lastError().orElse(null));
	}
}
