package cc.fascinated.prism.analytics.metadata.service;

import cc.fascinated.prism.analytics.metadata.dto.SegmentRequest;
import cc.fascinated.prism.analytics.metadata.dto.SegmentResponse;
import cc.fascinated.prism.analytics.metadata.dto.SegmentUpdateRequest;
import cc.fascinated.prism.analytics.metadata.model.SegmentRow;
import cc.fascinated.prism.analytics.metadata.repository.SegmentRepository;
import cc.fascinated.prism.analytics.query.compiler.actor.SegmentCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.SegmentNode;
import cc.fascinated.prism.analytics.registry.model.EventDefinitionId;
import cc.fascinated.prism.analytics.registry.repository.EventDefinitionRepository;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages a project's saved segments. A segment is a predicate, never a list of actors: membership is computed from
 * events each time a query names the segment, so a saved segment cannot go stale.
 */
@Service
public class SegmentService {

	/** The most segments a project may hold. Also the size of a full list, so one read returns every segment. */
	public static final int MAX_SEGMENTS_PER_PROJECT = 100;

	private static final String NAME_CONSTRAINT = "saved_segments_project_id_name_key";

	private final SegmentRepository segmentRepository;
	private final ProjectRepository projectRepository;
	private final EventDefinitionRepository eventDefinitionRepository;
	private final AccessService accessService;
	private final AuditService auditService;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public SegmentService(SegmentRepository segmentRepository, ProjectRepository projectRepository,
		EventDefinitionRepository eventDefinitionRepository, AccessService accessService, AuditService auditService,
		ObjectMapper objectMapper, Clock clock) {
		this.segmentRepository = segmentRepository;
		this.projectRepository = projectRepository;
		this.eventDefinitionRepository = eventDefinitionRepository;
		this.accessService = accessService;
		this.auditService = auditService;
		this.objectMapper = objectMapper;
		this.clock = clock;
	}

	/**
	 * Lists a project's segments by name. Readable while the project is archived.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @return the segments
	 * @throws ApiException 404 {@code project_not_found}, 403 {@code forbidden}
	 */
	@Transactional(readOnly = true)
	public List<SegmentResponse> list(UUID userId, UUID projectId) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return segmentRepository.listOfProject(projectId, PageRequest.of(0, MAX_SEGMENTS_PER_PROJECT)).stream()
			.map(this::toResponse).toList();
	}

	/**
	 * Reads one segment.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @return the segment
	 * @throws ApiException 404 {@code segment_not_found}, 404 {@code project_not_found}, 403 {@code forbidden}
	 */
	@Transactional(readOnly = true)
	public SegmentResponse get(UUID userId, UUID projectId, UUID segmentId) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return toResponse(findSegment(projectId, segmentId));
	}

	/**
	 * Saves a new segment. The predicate's events must already be recorded for the project, so a segment cannot name an
	 * event that never arrives. The project row is locked so concurrent creates cannot pass the limit together.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param request the name and predicate
	 * @return the new segment
	 * @throws ApiException 400 {@code invalid_segment} for a predicate out of bounds, 400 {@code unknown_event_name} for an
	 *                      event the project has not recorded, 409 {@code segment_exists} for a name already in use, 409
	 *                      {@code segment_limit_reached} when the project holds {@link #MAX_SEGMENTS_PER_PROJECT} segments,
	 *                      409 {@code project_archived}, 403 {@code forbidden} without the settings permission
	 */
	@Transactional
	public SegmentResponse create(UUID userId, UUID projectId, SegmentRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		String name = request.name().strip();
		SegmentCompiler.validate(request.predicate());
		requireRecordedEvents(projectId, request.predicate());
		projectRepository.findByIdForUpdate(projectId);
		if (segmentRepository.countOfProject(projectId) >= MAX_SEGMENTS_PER_PROJECT) {
			throw new ApiException(HttpStatus.CONFLICT, "segment_limit_reached",
				"A project can hold at most " + MAX_SEGMENTS_PER_PROJECT + " segments. Delete one before adding another");
		}
		SegmentRow row = new SegmentRow(projectId, name, writePredicate(request.predicate()), clock.instant());
		try {
			segmentRepository.saveAndFlush(row);
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, NAME_CONSTRAINT, "segment_exists",
				"A segment with this name already exists");
		}
		auditService.record(AuditEvent.of(AuditAction.SEGMENT_CREATED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.SEGMENT, row.getId()).detail(AuditDetailKey.NAME, name));
		return new SegmentResponse(row.getId(), name, row.getRevision(), row.getUpdatedAt(), request.predicate());
	}

	/**
	 * Changes a segment's name and predicate. The write only lands when the revision the caller read is still current.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @param request the revision read, the name and the predicate
	 * @return the segment after the change
	 * @throws ApiException 400 {@code invalid_segment}, 400 {@code unknown_event_name}, 404 {@code segment_not_found}, 409
	 *                      {@code segment_exists} when the name is in use, 409 {@code version_conflict} when the segment
	 *                      changed since it was read, 409 {@code project_archived}, 403 {@code forbidden}
	 */
	@Transactional
	public SegmentResponse update(UUID userId, UUID projectId, UUID segmentId, SegmentUpdateRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		findSegment(projectId, segmentId);
		String name = request.name().strip();
		SegmentCompiler.validate(request.predicate());
		requireRecordedEvents(projectId, request.predicate());
		int changed;
		try {
			changed = segmentRepository.updateOfProject(projectId, segmentId, request.expectedRevision(), name,
				writePredicate(request.predicate()), clock.instant());
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, NAME_CONSTRAINT, "segment_exists",
				"A segment with this name already exists");
		}
		if (changed == 0) {
			throw versionConflict();
		}
		auditService.record(AuditEvent.of(AuditAction.SEGMENT_UPDATED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.SEGMENT, segmentId).detail(AuditDetailKey.NAME, name));
		return toResponse(findSegment(projectId, segmentId));
	}

	/**
	 * Deletes a segment. Queries that name it stop matching: nothing else is stored about its members.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param segmentId the segment's ID
	 * @param expectedRevision the revision the caller read
	 * @throws ApiException 404 {@code segment_not_found}, 409 {@code version_conflict}, 409 {@code project_archived}, 403
	 *                      {@code forbidden}
	 */
	@Transactional
	public void delete(UUID userId, UUID projectId, UUID segmentId, long expectedRevision) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		SegmentRow current = findSegment(projectId, segmentId);
		if (segmentRepository.deleteOfProject(projectId, segmentId, expectedRevision) == 0) {
			throw versionConflict();
		}
		auditService.record(AuditEvent.of(AuditAction.SEGMENT_DELETED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.SEGMENT, segmentId).detail(AuditDetailKey.NAME, current.getName()));
	}

	/**
	 * Reads a segment's predicate for a query. The lookup is scoped to the project, so a segment of another project is
	 * never found.
	 *
	 * @param projectId the project the query runs in
	 * @param segmentId the segment's ID
	 * @return the predicate, empty when the project holds no such segment
	 */
	@Transactional(readOnly = true)
	public Optional<SegmentNode> findPredicate(UUID projectId, UUID segmentId) {
		return segmentRepository.findOfProject(projectId, segmentId).map(this::readPredicate);
	}

	private SegmentRow findSegment(UUID projectId, UUID segmentId) {
		return segmentRepository.findOfProject(projectId, segmentId).orElseThrow(() -> new ApiException(
			HttpStatus.NOT_FOUND, "segment_not_found", "Segment not found"));
	}

	/**
	 * Refuses a predicate that names an event the project has not recorded.
	 *
	 * @throws ApiException 400 {@code unknown_event_name} naming the first unknown event
	 */
	private void requireRecordedEvents(UUID projectId, SegmentNode predicate) {
		for (String eventName : SegmentCompiler.eventNames(predicate)) {
			if (!eventDefinitionRepository.existsById(new EventDefinitionId(projectId, eventName))) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "unknown_event_name",
					"The event " + eventName + " has not been recorded in this project");
			}
		}
	}

	private String writePredicate(SegmentNode predicate) {
		return objectMapper.writeValueAsString(predicate);
	}

	private SegmentNode readPredicate(SegmentRow row) {
		return objectMapper.readValue(row.getPredicate(), SegmentNode.class);
	}

	private SegmentResponse toResponse(SegmentRow row) {
		return new SegmentResponse(row.getId(), row.getName(), row.getRevision(), row.getUpdatedAt(),
			readPredicate(row));
	}

	private static ApiException versionConflict() {
		return new ApiException(HttpStatus.CONFLICT, "version_conflict",
			"The segment changed since it was read. Reload it and try again");
	}
}
