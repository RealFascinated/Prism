package cc.fascinated.prism.analytics.registry.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.analytics.registry.dto.EventNameResponse;
import cc.fascinated.prism.analytics.registry.dto.PropertyResponse;
import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
public class RegistryController {

	private final PropertyRegistryService registryService;

	public RegistryController(PropertyRegistryService registryService) {
		this.registryService = registryService;
	}

	@Operation(summary = "List property keys", description = "Keys seen on events, with their types. New keys can take a few minutes to appear")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping("/properties")
	public List<PropertyResponse> properties(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Parameter(description = "Only keys of this event") @RequestParam(name = "event_name", required = false) String eventName,
		@Parameter(description = "Number of keys to return") @RequestParam(required = false) Integer limit) {
		return registryService.listProperties(currentUser.id(), projectId, eventName, limit);
	}

	@Operation(summary = "List event names", description = "Names seen on events. New names can take a few minutes to appear")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping("/event-names")
	public List<EventNameResponse> eventNames(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Parameter(description = "Only names starting with this text") @RequestParam(required = false) String prefix,
		@Parameter(description = "Number of names to return") @RequestParam(required = false) Integer limit) {
		return registryService.listEventNames(currentUser.id(), projectId, prefix, limit);
	}
}
