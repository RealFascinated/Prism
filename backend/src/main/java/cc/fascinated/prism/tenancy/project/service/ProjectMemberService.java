package cc.fascinated.prism.tenancy.project.service;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.tenancy.org.model.OrgMemberId;
import cc.fascinated.prism.tenancy.org.repository.OrgMemberRepository;
import cc.fascinated.prism.tenancy.project.dto.ProjectMemberResponse;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberId;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberRow;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.repository.ProjectMemberRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The members of a project. Only existing org members can be added; the database enforces that too.
 */
@Service
public class ProjectMemberService {

	private static final String ALREADY_MEMBER_DETAIL = "This user is already a member of the project";

	private final ProjectMemberRepository projectMemberRepository;
	private final OrgMemberRepository orgMemberRepository;
	private final AccessService accessService;
	private final AuditService auditService;
	private final Clock clock;

	public ProjectMemberService(ProjectMemberRepository projectMemberRepository,
		OrgMemberRepository orgMemberRepository, AccessService accessService, AuditService auditService,
		Clock clock) {
		this.projectMemberRepository = projectMemberRepository;
		this.orgMemberRepository = orgMemberRepository;
		this.accessService = accessService;
		this.auditService = auditService;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<ProjectMemberResponse> listMembers(UUID userId, UUID projectId) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return projectMemberRepository.findMembersOfProject(projectId);
	}

	/**
	 * Adds an org member to a project.
	 *
	 * @param actorId the acting user
	 * @param projectId the project
	 * @param targetUserId the user to add
	 * @param role the role to give
	 * @return the new member
	 * @throws ApiException 404 {@code member_not_found} when the user is not in the project's org, 409
	 * {@code already_member}, 409 {@code project_archived}
	 */
	@Transactional
	public ProjectMemberResponse addMember(UUID actorId, UUID projectId, UUID targetUserId, ProjectRole role) {
		ProjectAccess access = accessService.requireActiveProjectPermission(actorId, projectId,
			ProjectPermission.MANAGE_MEMBERS);
		UUID orgId = access.project().getOrgId();
		if (!orgMemberRepository.existsById(new OrgMemberId(orgId, targetUserId))) {
			throw memberNotFound("Only members of the organisation can be added to a project");
		}
		ProjectMemberId id = new ProjectMemberId(projectId, targetUserId);
		if (projectMemberRepository.existsById(id)) {
			throw new ApiException(HttpStatus.CONFLICT, "already_member", ALREADY_MEMBER_DETAIL);
		}
		try {
			projectMemberRepository.saveAndFlush(new ProjectMemberRow(id, orgId, role, clock.instant()));
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, "project_members_pkey", "already_member",
				ALREADY_MEMBER_DETAIL);
		}
		recordMember(AuditAction.PROJECT_MEMBER_ADDED, actorId, orgId, projectId, targetUserId, role);
		return projectMemberRepository.findMemberOfProject(projectId, targetUserId).orElseThrow();
	}

	/**
	 * Changes a project member's role.
	 *
	 * @param actorId the acting user
	 * @param projectId the project
	 * @param targetUserId the member whose role changes
	 * @param role the role to assign
	 * @return the updated member
	 * @throws ApiException 404 {@code member_not_found}, 409 {@code project_archived}
	 */
	@Transactional
	public ProjectMemberResponse changeRole(UUID actorId, UUID projectId, UUID targetUserId, ProjectRole role) {
		ProjectAccess access = accessService.requireActiveProjectPermission(actorId, projectId,
			ProjectPermission.MANAGE_MEMBERS);
		ProjectMemberRow member = findMember(projectId, targetUserId);
		ProjectRole previousRole = member.getRole();
		member.changeRole(role);
		projectMemberRepository.flush();
		auditService.record(AuditEvent.of(AuditAction.PROJECT_MEMBER_CHANGED).actor(actorId)
			.org(access.project().getOrgId()).project(projectId).target(AuditTargetType.USER, targetUserId)
			.detail(AuditDetailKey.ROLE, role).detail(AuditDetailKey.PREVIOUS_ROLE, previousRole));
		return projectMemberRepository.findMemberOfProject(projectId, targetUserId).orElseThrow();
	}

	/**
	 * Removes a member from a project. The user stays in the org.
	 *
	 * @param actorId the acting user
	 * @param projectId the project
	 * @param targetUserId the member to remove
	 * @throws ApiException 404 {@code member_not_found}, 409 {@code project_archived}
	 */
	@Transactional
	public void removeMember(UUID actorId, UUID projectId, UUID targetUserId) {
		ProjectAccess access = accessService.requireActiveProjectPermission(actorId, projectId,
			ProjectPermission.MANAGE_MEMBERS);
		ProjectMemberRow member = findMember(projectId, targetUserId);
		projectMemberRepository.delete(member);
		recordMember(AuditAction.PROJECT_MEMBER_REMOVED, actorId, access.project().getOrgId(), projectId,
			targetUserId, member.getRole());
	}

	private void recordMember(AuditAction action, UUID actorId, UUID orgId, UUID projectId, UUID targetUserId,
		ProjectRole role) {
		auditService.record(AuditEvent.of(action).actor(actorId).org(orgId).project(projectId)
			.target(AuditTargetType.USER, targetUserId).detail(AuditDetailKey.ROLE, role));
	}

	private ProjectMemberRow findMember(UUID projectId, UUID userId) {
		return projectMemberRepository.findById(new ProjectMemberId(projectId, userId))
			.orElseThrow(() -> memberNotFound("Member not found"));
	}

	private static ApiException memberNotFound(String detail) {
		return new ApiException(HttpStatus.NOT_FOUND, "member_not_found", detail);
	}
}
