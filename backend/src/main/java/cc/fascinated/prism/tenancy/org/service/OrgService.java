package cc.fascinated.prism.tenancy.org.service;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.OrgPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.tenancy.org.dto.OrgMemberResponse;
import cc.fascinated.prism.tenancy.org.dto.OrgResponse;
import cc.fascinated.prism.tenancy.org.model.OrgMemberId;
import cc.fascinated.prism.tenancy.org.model.OrgMemberRow;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.org.model.OrgRow;
import cc.fascinated.prism.tenancy.org.repository.OrgMemberRepository;
import cc.fascinated.prism.tenancy.org.repository.OrgRepository;
import cc.fascinated.prism.tenancy.org.task.OrgTasks;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import cc.fascinated.prism.tenancy.project.service.ProjectCleanupService;
import cc.fascinated.prism.tenancy.project.task.ProjectTasks;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Organisations and their members. Every operation asks {@link AccessService} first, so permissions are never
 * decided here.
 */
@Service
public class OrgService {

	private final OrgRepository orgRepository;
	private final OrgMemberRepository orgMemberRepository;
	private final ProjectRepository projectRepository;
	private final AccessService accessService;
	private final SchedulerClient schedulerClient;
	private final AuditService auditService;
	private final Clock clock;
	private final ProjectCleanupService projectCleanupService;

	public OrgService(OrgRepository orgRepository, OrgMemberRepository orgMemberRepository,
		ProjectRepository projectRepository, AccessService accessService, SchedulerClient schedulerClient,
		AuditService auditService, Clock clock, ProjectCleanupService projectCleanupService) {
		this.orgRepository = orgRepository;
		this.orgMemberRepository = orgMemberRepository;
		this.projectRepository = projectRepository;
		this.accessService = accessService;
		this.schedulerClient = schedulerClient;
		this.auditService = auditService;
		this.clock = clock;
		this.projectCleanupService = projectCleanupService;
	}

	/**
	 * Creates an org and makes the caller its owner.
	 *
	 * @param userId the creating user
	 * @param name the display name
	 * @param slug the unique URL-safe handle
	 * @return the new org with the caller's role
	 * @throws ApiException 409 {@code slug_taken} when the slug is in use
	 */
	@Transactional
	public OrgResponse createOrg(UUID userId, String name, String slug) {
		Instant now = clock.instant();
		OrgRow org = new OrgRow(slug, name.strip(), now);
		saveOrgOrThrowSlugTaken(org);
		orgMemberRepository.save(new OrgMemberRow(new OrgMemberId(org.getId(), userId), OrgRole.OWNER, now));
		auditService.record(AuditEvent.of(AuditAction.ORG_CREATED).actor(userId).org(org.getId())
			.target(AuditTargetType.ORG, org.getId()).detail(AuditDetailKey.NAME, org.getName())
			.detail(AuditDetailKey.SLUG, org.getSlug()));
		return toResponse(org, OrgRole.OWNER);
	}

	public List<OrgResponse> listOrgs(UUID userId) {
		return orgMemberRepository.findOrgsOfUser(userId);
	}

	public OrgResponse getOrg(UUID userId, UUID orgId) {
		OrgRole role = accessService.requireOrgPermission(userId, orgId, OrgPermission.VIEW);
		return toResponse(findOrg(orgId), role);
	}

	/**
	 * Changes an org's name and/or slug; fields left {@code null} are kept.
	 *
	 * @param userId the acting user
	 * @param name the new name, or {@code null}
	 * @param slug the new slug, or {@code null}
	 * @return the updated org with the caller's role
	 * @throws ApiException 409 {@code slug_taken} when the slug is in use
	 */
	@Transactional
	public OrgResponse updateOrg(UUID userId, UUID orgId, String name, String slug) {
		OrgRole role = accessService.requireOrgPermission(userId, orgId, OrgPermission.EDIT_SETTINGS);
		OrgRow org = findOrg(orgId);
		if (name != null) {
			org.rename(name.strip());
		}
		if (slug != null) {
			org.changeSlug(slug);
		}
		saveOrgOrThrowSlugTaken(org);
		return toResponse(org, role);
	}

	public List<OrgMemberResponse> listMembers(UUID userId, UUID orgId) {
		accessService.requireOrgPermission(userId, orgId, OrgPermission.VIEW);
		return orgMemberRepository.findMembersOfOrg(orgId);
	}

	/**
	 * Changes a member's role. The org row is locked first so two concurrent changes cannot both demote the owners.
	 *
	 * @param actorId the acting user
	 * @param targetUserId the member whose role changes
	 * @param newRole the role to assign
	 * @throws ApiException 404 {@code member_not_found}, 403 {@code forbidden}, 409 {@code last_owner}
	 * or {@code cannot_change_own_role}
	 */
	@Transactional
	public OrgMemberResponse changeMemberRole(UUID actorId, UUID orgId, UUID targetUserId, OrgRole newRole) {
		OrgRole actorRole = accessService.requireOrgPermission(actorId, orgId, OrgPermission.MANAGE_MEMBERS);
		if (actorId.equals(targetUserId)) {
			throw new ApiException(HttpStatus.CONFLICT, "cannot_change_own_role", "You can't change your own role.");
		}
		lockOrg(orgId);
		OrgMemberRow target = findMember(orgId, targetUserId);
		accessService.requireCanManageMember(actorRole, target.getRole(), newRole);
		if (target.getRole() == OrgRole.OWNER && newRole != OrgRole.OWNER) {
			requireAnotherOwner(orgId);
		}
		OrgRole previousRole = target.getRole();
		target.changeRole(newRole);
		orgMemberRepository.flush();
		auditService.record(AuditEvent.of(AuditAction.ORG_MEMBER_ROLE_CHANGED).actor(actorId).org(orgId)
			.target(AuditTargetType.USER, targetUserId).detail(AuditDetailKey.ROLE, newRole)
			.detail(AuditDetailKey.PREVIOUS_ROLE, previousRole));
		return orgMemberRepository.findMemberOfOrg(orgId, targetUserId).orElseThrow();
	}

	/**
	 * Removes a member. Any member may remove themselves (leave the org); removing someone else needs
	 * member-management rights.
	 *
	 * @param actorId the acting user
	 * @param targetUserId the member to remove
	 * @throws ApiException 404 {@code member_not_found}, 403 {@code forbidden}, 409 {@code last_owner}
	 */
	@Transactional
	public void removeMember(UUID actorId, UUID orgId, UUID targetUserId) {
		boolean leaving = actorId.equals(targetUserId);
		OrgRole actorRole = accessService.requireOrgPermission(actorId, orgId,
			leaving ? OrgPermission.VIEW : OrgPermission.MANAGE_MEMBERS);
		lockOrg(orgId);
		OrgMemberRow target = findMember(orgId, targetUserId);
		if (!leaving) {
			accessService.requireCanManageMember(actorRole, target.getRole(), null);
		}
		if (target.getRole() == OrgRole.OWNER) {
			requireAnotherOwner(orgId);
		}
		orgMemberRepository.delete(target);
		auditService.record(AuditEvent.of(leaving ? AuditAction.ORG_MEMBER_LEFT : AuditAction.ORG_MEMBER_REMOVED)
			.actor(actorId).org(orgId).target(AuditTargetType.USER, targetUserId)
			.detail(AuditDetailKey.ROLE, target.getRole()));
	}

	/**
	 * Requests the deletion of an org with all its projects. Everything stops being visible at once; the events, the
	 * projects and finally the org are removed by background tasks.
	 *
	 * @param userId the acting user
	 * @throws ApiException 404 {@code org_not_found} for a non-member, 403 {@code forbidden} for a non-owner
	 */
	@Transactional
	public void deleteOrg(UUID userId, UUID orgId) {
		accessService.requireOrgPermission(userId, orgId, OrgPermission.DELETE);
		Instant now = clock.instant();
		OrgRow org = findOrg(orgId);
		org.requestDeletion(now);
		orgRepository.saveAndFlush(org);
		projectRepository.requestDeletionOfOrg(orgId, now);
		auditService.record(AuditEvent.of(AuditAction.ORG_DELETED).actor(userId).org(orgId)
			.target(AuditTargetType.ORG, orgId).detail(AuditDetailKey.NAME, org.getName()));
		Instant deletionStartsAt = projectCleanupService.deletionStartsAt(now);
		for (UUID projectId : projectRepository.findAllIdsOfOrg(orgId)) {
			schedulerClient.scheduleIfNotExists(ProjectTasks.DELETE_PROJECT.instance(projectId.toString())
				.data(projectId).build(), deletionStartsAt);
		}
		schedulerClient.scheduleIfNotExists(OrgTasks.DELETE_ORG.instance(orgId.toString()).data(orgId).build(), now);
	}

	private void saveOrgOrThrowSlugTaken(OrgRow org) {
		try {
			orgRepository.saveAndFlush(org);
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, "orgs_slug_key", "slug_taken", "This slug is already in use");
		}
	}

	private void requireAnotherOwner(UUID orgId) {
		if (orgMemberRepository.countByOrgAndRole(orgId, OrgRole.OWNER) <= 1) {
			throw new ApiException(HttpStatus.CONFLICT, "last_owner",
				"An organisation needs at least one owner. Make someone else an owner first");
		}
	}

	private void lockOrg(UUID orgId) {
		orgRepository.findByIdForUpdate(orgId).orElseThrow(AccessService::orgNotFound);
	}

	private OrgRow findOrg(UUID orgId) {
		return orgRepository.findById(orgId).orElseThrow(AccessService::orgNotFound);
	}

	private OrgMemberRow findMember(UUID orgId, UUID userId) {
		return orgMemberRepository.findById(new OrgMemberId(orgId, userId)).orElseThrow(
			() -> new ApiException(HttpStatus.NOT_FOUND, "member_not_found", "Member not found"));
	}

	private static OrgResponse toResponse(OrgRow org, OrgRole role) {
		return new OrgResponse(org.getId(), org.getSlug(), org.getName(), role, org.getCreatedAt());
	}
}
