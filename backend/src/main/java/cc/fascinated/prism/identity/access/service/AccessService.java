package cc.fascinated.prism.identity.access.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.tenancy.org.model.OrgMemberId;
import cc.fascinated.prism.tenancy.org.model.OrgMemberRow;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.org.repository.OrgMemberRepository;
import cc.fascinated.prism.tenancy.org.repository.OrgRepository;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberId;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberRow;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectMemberRepository;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import cc.fascinated.prism.identity.user.UserRepository;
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
	private final OrgRepository orgRepository;
	private final ProjectRepository projectRepository;
	private final ProjectMemberRepository projectMemberRepository;
	private final UserRepository userRepository;

	public AccessService(OrgMemberRepository orgMemberRepository, OrgRepository orgRepository,
		ProjectRepository projectRepository, ProjectMemberRepository projectMemberRepository,
		UserRepository userRepository) {
		this.orgMemberRepository = orgMemberRepository;
		this.orgRepository = orgRepository;
		this.projectRepository = projectRepository;
		this.projectMemberRepository = projectMemberRepository;
		this.userRepository = userRepository;
	}

	/**
	 * Checks that a user holds a permission in an org. A user outside the org gets the same not-found as a missing
	 * org, so the existence of an org is never revealed to non-members. An org being deleted counts as missing.
	 *
	 * @param userId the acting user
	 * @param orgId the org
	 * @param permission the action being attempted
	 * @return the user's role in the org
	 * @throws ApiException 404 {@code org_not_found} for a non-member, 403 {@code forbidden} for a member without
	 * the permission
	 */
	public OrgRole requireOrgPermission(UUID userId, UUID orgId, OrgPermission permission) {
		OrgRole role = orgMemberRepository.findById(new OrgMemberId(orgId, userId)).map(OrgMemberRow::getRole)
			.orElseThrow(AccessService::orgNotFound);
		if (!orgRepository.existsById(orgId)) {
			throw orgNotFound();
		}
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
	 * @param projectId the project
	 * @param permission the action being attempted
	 * @return the project and the role the user effectively holds in it
	 * @throws ApiException 404 {@code project_not_found} when the project is missing or not visible to the user,
	 * 403 {@code forbidden} when the user's role lacks the permission
	 */
	public ProjectAccess requireProjectPermission(UUID userId, UUID projectId, ProjectPermission permission) {
		ProjectRow project = projectRepository.findById(projectId).orElseThrow(AccessService::projectNotFound);
		OrgRole orgRole = orgMemberRepository.findById(new OrgMemberId(project.getOrgId(), userId))
			.map(OrgMemberRow::getRole).orElse(null);
		if (orgRole == null) {
			return requireSystemProjectPermission(userId, project, permission);
		}
		ProjectRole role = OrgPermission.MANAGE_PROJECTS.isGrantedTo(orgRole) ? ORG_MANAGER_PROJECT_ROLE
			: projectMemberRepository.findById(new ProjectMemberId(projectId, userId)).map(ProjectMemberRow::getRole)
				.orElseThrow(AccessService::projectNotFound);
		if (!permission.isGrantedTo(role)) {
			throw forbidden();
		}
		return new ProjectAccess(project, role);
	}

	/**
	 * Decides access for a user who is not a member of the project's org. Only instance admins reach the system
	 * project (the one that holds Prism's own metrics, in an org nobody is a member of); for everyone else, and for
	 * every other project, it is the same not-found as a project that does not exist. Admins hold the viewer role
	 * there: the project is read-only, since its dashboard is defined in code and nothing in it is theirs to change.
	 */
	private ProjectAccess requireSystemProjectPermission(UUID userId, ProjectRow project, ProjectPermission permission) {
		if (!orgRepository.isSystem(project.getOrgId()) || !userRepository.isAdmin(userId)) {
			throw projectNotFound();
		}
		if (!permission.isGrantedTo(SYSTEM_PROJECT_ROLE)) {
			throw forbidden();
		}
		return new ProjectAccess(project, SYSTEM_PROJECT_ROLE);
	}

	/**
	 * Like {@link #requireProjectPermission}, for actions that change the project: an archived project is read-only,
	 * so the change is refused after the permission check passes.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param permission the action being attempted
	 * @return the project and the role the user effectively holds in it
	 * @throws ApiException the failures of {@link #requireProjectPermission}, plus 409 {@code project_archived}
	 */
	public ProjectAccess requireActiveProjectPermission(UUID userId, UUID projectId, ProjectPermission permission) {
		ProjectAccess access = requireProjectPermission(userId, projectId, permission);
		if (access.project().isArchived()) {
			throw new ApiException(HttpStatus.CONFLICT, "project_archived",
				"The project is archived. Unarchive it to make changes");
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
