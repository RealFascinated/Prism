package cc.fascinated.prism.analytics.metadata.controller;

import cc.fascinated.prism.analytics.metadata.dto.SegmentRequest;
import cc.fascinated.prism.analytics.metadata.dto.SegmentResponse;
import cc.fascinated.prism.analytics.metadata.dto.SegmentUpdateRequest;
import cc.fascinated.prism.analytics.metadata.service.SegmentService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The saved segments of a project. Reads need view access; writes need settings access and a live project.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/segments")
public class SegmentController {

	private final SegmentService segmentService;

	public SegmentController(SegmentService segmentService) {
		this.segmentService = segmentService;
	}

	/**
	 * Lists the project's segments.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @return the segments, by name
	 */
	@Operation(summary = "List segments")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping
	public List<SegmentResponse> list(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return segmentService.list(currentUser.id(), projectId);
	}

	/**
	 * Reads one segment.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @return the segment
	 */
	@Operation(summary = "Get a segment")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping("/{segmentId}")
	public SegmentResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID segmentId) {
		return segmentService.get(currentUser.id(), projectId, segmentId);
	}

	/**
	 * Saves a segment for queries to name.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param request the name and predicate
	 * @return the new segment
	 */
	@Operation(summary = "Create a segment")
	@ApiResponse(responseCode = "201")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public SegmentResponse create(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody SegmentRequest request) {
		return segmentService.create(currentUser.id(), projectId, request);
	}

	/**
	 * Changes a segment's name and predicate.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @param request the revision read, the name and the predicate
	 * @return the segment after the change
	 */
	@Operation(summary = "Update a segment")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PutMapping("/{segmentId}")
	public SegmentResponse update(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID segmentId, @Valid @RequestBody SegmentUpdateRequest request) {
		return segmentService.update(currentUser.id(), projectId, segmentId, request);
	}

	/**
	 * Deletes a segment.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @param expectedRevision the revision the segment had when it was read
	 */
	@Operation(summary = "Delete a segment")
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@DeleteMapping("/{segmentId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID segmentId,
		@Parameter(description = "The revision the segment had when it was read") @RequestParam long expectedRevision) {
		segmentService.delete(currentUser.id(), projectId, segmentId, expectedRevision);
	}
}
