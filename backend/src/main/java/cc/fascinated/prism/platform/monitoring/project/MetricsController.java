package cc.fascinated.prism.platform.monitoring.project;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MetricsController {

	private final MetricsLocator locator;

	public MetricsController(MetricsLocator locator) {
		this.locator = locator;
	}

	@Operation(summary = "Get Prism's own metrics dashboard", description = "Administrators only")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@GetMapping("/api/v1/admin/metrics")
	public MetricsLocationResponse metrics(@CurrentUser AuthenticatedUser currentUser) {
		currentUser.requireAdmin();
		return locator.locate();
	}
}
