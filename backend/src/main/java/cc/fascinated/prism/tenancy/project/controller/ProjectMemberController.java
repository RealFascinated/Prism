package cc.fascinated.prism.tenancy.project.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.tenancy.project.dto.member.AddProjectMemberRequest;
import cc.fascinated.prism.tenancy.project.dto.member.ProjectMemberResponse;
import cc.fascinated.prism.tenancy.project.dto.member.UpdateProjectMemberRequest;
import cc.fascinated.prism.tenancy.project.service.ProjectMemberService;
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
@RequestMapping("/api/v1/projects/{projectId}/members")
public class ProjectMemberController {

	private final ProjectMemberService projectMemberService;

	public ProjectMemberController(ProjectMemberService projectMemberService) {
		this.projectMemberService = projectMemberService;
	}

	@Operation(summary = "List project members")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The project's members")
	@ApiResponse(responseCode = "404")
	@GetMapping
	public List<ProjectMemberResponse> list(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId) {
		return projectMemberService.listMembers(currentUser.id(), projectId);
	}

	@Operation(summary = "Add a project member", description = "The user must already be in the organisation")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "The new member")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ProjectMemberResponse add(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody AddProjectMemberRequest request) {
		return projectMemberService.addMember(currentUser.id(), projectId, request.userId(), request.role());
	}

	@Operation(summary = "Change a member's role")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The updated member")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PatchMapping("/{userId}")
	public ProjectMemberResponse changeRole(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId, @PathVariable UUID userId,
		@Valid @RequestBody UpdateProjectMemberRequest request) {
		return projectMemberService.changeRole(currentUser.id(), projectId, userId, request.role());
	}

	@Operation(summary = "Remove a member from the project")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Removed")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@DeleteMapping("/{userId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void remove(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID userId) {
		projectMemberService.removeMember(currentUser.id(), projectId, userId);
	}
}
