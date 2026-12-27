package cc.fascinated.prism.tenancy.project.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.tenancy.project.dto.CreateProjectRequest;
import cc.fascinated.prism.tenancy.project.dto.ProjectResponse;
import cc.fascinated.prism.tenancy.project.dto.UpdateProjectRequest;
import cc.fascinated.prism.tenancy.project.service.ProjectService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ProjectController {

	private final ProjectService projectService;

	public ProjectController(ProjectService projectService) {
		this.projectService = projectService;
	}

	@Operation(summary = "Create a project")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "The new project")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PostMapping("/orgs/{orgId}/projects")
	@ResponseStatus(HttpStatus.CREATED)
	public ProjectResponse create(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@Valid @RequestBody CreateProjectRequest request) {
		return projectService.createProject(currentUser.id(), orgId, request.name(), request.slug(),
			request.retentionDays(), request.type());
	}

	@Operation(summary = "List projects")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The projects you can see, with your role in each")
	@ApiResponse(responseCode = "404")
	@GetMapping("/orgs/{orgId}/projects")
	public List<ProjectResponse> list(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId) {
		return projectService.listProjects(currentUser.id(), orgId);
	}

	@Operation(summary = "Get a project")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The project, with your role")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}")
	public ProjectResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return projectService.getProject(currentUser.id(), projectId);
	}

	@Operation(summary = "Update a project")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The updated project")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PatchMapping("/projects/{projectId}")
	public ProjectResponse update(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody UpdateProjectRequest request) {
		return projectService.updateProject(currentUser.id(), projectId, request.name(), request.slug(),
			request.retentionDays());
	}

	@Operation(summary = "Archive a project", description = "Stops ingest and makes the project read-only")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The archived project")
	@ApiResponse(responseCode = "404")
	@PostMapping("/projects/{projectId}/archive")
	public ProjectResponse archive(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return projectService.archiveProject(currentUser.id(), projectId);
	}

	@Operation(summary = "Delete a project", description = "Deletes the project and all its events. Completes asynchronously")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "202", description = "Deletion started")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@DeleteMapping("/projects/{projectId}")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void delete(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		projectService.deleteProject(currentUser.id(), projectId);
	}

	@Operation(summary = "Delete a project's data", description = "Deletes every event, metric, actor and definition of the "
		+ "project. The project, its members, keys, dashboards and actor kind rules are kept. Completes asynchronously")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "202", description = "Data deletion started")
	@ApiResponse(responseCode = "404")
	@DeleteMapping("/projects/{projectId}/data")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void deleteData(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		projectService.deleteProjectData(currentUser.id(), projectId);
	}

	@Operation(summary = "Unarchive a project")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The restored project")
	@ApiResponse(responseCode = "404")
	@PostMapping("/projects/{projectId}/unarchive")
	public ProjectResponse unarchive(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return projectService.unarchiveProject(currentUser.id(), projectId);
	}
}
