package cc.fascinated.prism.identity.access.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.org.repository.OrgMemberRepository;
import cc.fascinated.prism.tenancy.project.dto.lookup.ProjectAccessLookup;
import cc.fascinated.prism.tenancy.project.dto.lookup.ProjectEntityAccessLookup;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.repository.ProjectAccessLookupQuery;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The single place that decides who may do what. Every access check in the API goes through here so the rules stay
 * in one spot. Project checks resolve the caller's org role first: org owners and admins are implicitly project
 * admins, everyone else needs to be a project member.
 */
@Service
public class AccessService {

	/** The project role org owners and admins hold in every project of their org. */
	public static final ProjectRole ORG_MANAGER_PROJECT_ROLE = ProjectRole.ADMIN;

	/** The project role instance admins hold in the system project: read-only, so Prism's own metrics cannot be changed. */
	private static final ProjectRole SYSTEM_PROJECT_ROLE = ProjectRole.VIEWER;

	private final OrgMemberRepository orgMemberRepository;
	private final ProjectRepository projectRepository;
	private final ProjectAccessLookupQuery projectAccessLookup;

	public AccessService(OrgMemberRepository orgMemberRepository, ProjectRepository projectRepository,
		ProjectAccessLookupQuery projectAccessLookup) {
		this.orgMemberRepository = orgMemberRepository;
		this.projectRepository = projectRepository;
		this.projectAccessLookup = projectAccessLookup;
	}

	/**
	 * Checks that a user holds a permission in an org. A user outside the org gets the same not-found as a missing
	 * org, so the existence of an org is never revealed to non-members. An org being deleted counts as missing.
	 *
	 * @param userId the acting user
	 * @param permission the action being attempted
	 * @return the user's role in the org
	 * @throws ApiException 404 {@code org_not_found} for a non-member, 403 {@code forbidden} for a member without
	 * the permission
	 */
	public OrgRole requireOrgPermission(UUID userId, UUID orgId, OrgPermission permission) {
		OrgRole role = orgMemberRepository.findRole(orgId, userId).orElseThrow(AccessService::orgNotFound);
		if (!permission.isGrantedTo(role)) {
			throw forbidden();
		}
		return role;
	}

	/**
	 * Checks that a user holds a permission in a project. A project the user cannot see gets the same not-found as a
	 * missing project, so its existence is never revealed.
	 *
	 * @param userId the acting user
	 * @param permission the action being attempted
	 * @return the project and the role the user effectively holds in it
	 * @throws ApiException 404 {@code project_not_found} when the project is missing or not visible to the user,
	 * 403 {@code forbidden} when the user's role lacks the permission
	 */
	public ProjectAccess requireProjectPermission(UUID userId, UUID projectId, ProjectPermission permission) {
		ProjectAccessLookup lookup = projectAccessLookup.findAccessLookup(projectId, userId)
			.orElseThrow(AccessService::projectNotFound);
		ProjectRole role = resolveProjectRole(lookup);
		if (!permission.isGrantedTo(role)) {
			throw forbidden();
		}
		return new ProjectAccess(lookup.project(), role);
	}

	private static ProjectRole resolveProjectRole(ProjectAccessLookup lookup) {
		return resolveProjectRole(lookup.orgRole(), lookup.projectRole(), lookup.systemOrg(), lookup.userRole());
	}

	private static ProjectRole resolveProjectRole(ProjectEntityAccessLookup lookup) {
		return resolveProjectRole(lookup.orgRole(), lookup.projectRole(), lookup.systemOrg(), lookup.userRole());
	}

	private static ProjectRole resolveProjectRole(OrgRole orgRole, ProjectRole projectRole, boolean systemOrg,
		UserRole userRole) {
		return findProjectRole(orgRole, projectRole, systemOrg, userRole).orElseThrow(AccessService::projectNotFound);
	}

	/**
	 * Decides the role a caller holds in a project. Org owners and admins hold the admin role everywhere in their
	 * org and other org members need to be project members. Only instance admins reach the system project (the one
	 * that holds Prism's own metrics, in an org nobody is a member of); for everyone else, and for every other
	 * project, a caller outside the org has no role. Admins hold the viewer role there: the project is read-only,
	 * since its dashboard is defined in code and nothing in it is theirs to change.
	 *
	 * @param orgRole the caller's role in the project's org, {@code null} for a non-member
	 * @param projectRole the caller's explicit role in the project, {@code null} when not added to it
	 * @param systemOrg whether the project's org is the instance-owned one
	 * @param userRole the caller's instance-level role
	 * @return the effective role, empty when the caller cannot see the project
	 */
	public static Optional<ProjectRole> findProjectRole(OrgRole orgRole, ProjectRole projectRole, boolean systemOrg,
		UserRole userRole) {
		if (orgRole == null) {
			if (!systemOrg || userRole != UserRole.ADMIN) {
				return Optional.empty();
			}
			return Optional.of(SYSTEM_PROJECT_ROLE);
		}
		if (OrgPermission.MANAGE_PROJECTS.isGrantedTo(orgRole)) {
			return Optional.of(ORG_MANAGER_PROJECT_ROLE);
		}
		return Optional.ofNullable(projectRole);
	}

	/**
	 * Like {@link #requireProjectPermission}, for actions that change the project: an archived project is read-only,
	 * so the change is refused after the permission check passes.
	 *
	 * @param userId the acting user
	 * @param permission the action being attempted
	 * @return the project and the role the user effectively holds in it
	 * @throws ApiException the failures of {@link #requireProjectPermission}, plus 409 {@code project_archived}
	 */
	public ProjectAccess requireActiveProjectPermission(UUID userId, UUID projectId, ProjectPermission permission) {
		ProjectAccess access = requireProjectPermission(userId, projectId, permission);
		if (access.project().isArchived()) {
			throw archived();
		}
		return access;
	}

	/**
	 * Checks a project permission and loads the managed project entity, for actions that change the project itself.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param permission the action being attempted
	 * @return the managed project entity and the role the user effectively holds in it
	 * @throws ApiException 404 {@code project_not_found} when the project is missing or not visible to the user,
	 * 403 {@code forbidden} when the user's role lacks the permission
	 */
	public ProjectEntityAccess requireProjectEntityPermission(UUID userId, UUID projectId, ProjectPermission permission) {
		ProjectEntityAccessLookup lookup = projectRepository.findEntityAccessLookup(projectId, userId)
			.orElseThrow(AccessService::projectNotFound);
		ProjectRole role = resolveProjectRole(lookup);
		if (!permission.isGrantedTo(role)) {
			throw forbidden();
		}
		return new ProjectEntityAccess(lookup.project(), role);
	}

	/**
	 * Like {@link #requireProjectEntityPermission}, refusing an archived project.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param permission the action being attempted
	 * @return the managed project entity and the role the user effectively holds in it
	 * @throws ApiException the failures of {@link #requireProjectEntityPermission}, plus 409 {@code project_archived}
	 */
	public ProjectEntityAccess requireActiveProjectEntityPermission(UUID userId, UUID projectId,
		ProjectPermission permission) {
		ProjectEntityAccess access = requireProjectEntityPermission(userId, projectId, permission);
		if (access.project().isArchived()) {
			throw archived();
		}
		return access;
	}

	/**
	 * Checks that an actor may change or remove another member. Owners may do anything; admins may only act on
	 * plain members and may not make anyone an owner.
	 *
	 * @param actorRole the acting member's role
	 * @param targetRole the role the target member currently has
	 * @param newRole the role being assigned, or {@code null} when the member is being removed
	 * @throws ApiException 403 {@code forbidden} when the actor may not do this
	 */
	public void requireCanManageMember(OrgRole actorRole, OrgRole targetRole, OrgRole newRole) {
		if (actorRole == OrgRole.OWNER) {
			return;
		}
		if (actorRole == OrgRole.ADMIN && targetRole == OrgRole.MEMBER && newRole != OrgRole.OWNER) {
			return;
		}
		throw forbidden();
	}

	private static ApiException archived() {
		return new ApiException(HttpStatus.CONFLICT, "project_archived",
			"The project is archived. Unarchive it to make changes");
	}

	public static ApiException orgNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "org_not_found", "Organisation not found");
	}

	public static ApiException projectNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "project_not_found", "Project not found");
	}

	private static ApiException forbidden() {
		return new ApiException(HttpStatus.FORBIDDEN, "forbidden", "You do not have permission to do this");
	}
}
