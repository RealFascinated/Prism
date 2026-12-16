package cc.fascinated.prism.analytics.pack.controller;

import cc.fascinated.prism.analytics.pack.dto.ProjectPackResponse;
import cc.fascinated.prism.analytics.pack.dto.ProjectTypeResponse;
import cc.fascinated.prism.analytics.pack.service.PackService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class PackController {

	private final PackService packService;

	public PackController(PackService packService) {
		this.packService = packService;
	}

	@Operation(summary = "List project types")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The project types you can create a project with")
	@GetMapping("/project-types")
	public List<ProjectTypeResponse> listTypes() {
		return packService.listTypes();
	}

	@Operation(summary = "Get a project's pack", description = "The pages, presets and event and metric descriptors of the project's type")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The project's pack")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}/pack")
	public ProjectPackResponse getPack(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return packService.getProjectPack(currentUser.id(), projectId);
	}
}
