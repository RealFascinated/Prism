package cc.fascinated.prism.identity.invite.service;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.OrgPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.common.security.SecureTokens;
import cc.fascinated.prism.common.time.Durations;
import cc.fascinated.prism.common.web.PublicUrlProperties;
import cc.fascinated.prism.identity.invite.config.InviteProperties;
import cc.fascinated.prism.identity.invite.dto.InvitePreviewResponse;
import cc.fascinated.prism.identity.invite.dto.InviteResponse;
import cc.fascinated.prism.identity.invite.dto.ProjectGrantRequest;
import cc.fascinated.prism.identity.invite.dto.ProjectGrantResponse;
import cc.fascinated.prism.identity.invite.model.InviteProjectGrantId;
import cc.fascinated.prism.identity.invite.model.InviteProjectGrantRow;
import cc.fascinated.prism.identity.invite.model.InviteRole;
import cc.fascinated.prism.identity.invite.model.InviteRow;
import cc.fascinated.prism.identity.invite.repository.InviteProjectGrantRepository;
import cc.fascinated.prism.identity.invite.repository.InviteRepository;
import cc.fascinated.prism.platform.mail.MailTemplate;
import cc.fascinated.prism.platform.mail.Mailer;
import cc.fascinated.prism.tenancy.org.model.OrgMemberId;
import cc.fascinated.prism.tenancy.org.model.OrgMemberRow;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.org.model.OrgRow;
import cc.fascinated.prism.tenancy.org.repository.OrgMemberRepository;
import cc.fascinated.prism.tenancy.org.repository.OrgRepository;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberId;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberRow;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectMemberRepository;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.identity.user.UserService;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invites to an org: owners and admins invite an email with an org role and optional project roles, and the invitee
 * redeems the emailed link. Like the other emailed tokens, only the SHA-256 of the token is stored and it works
 * once. Accepting proves the mailbox, so a new account is created already verified.
 */
@Service
public class InviteService {

	private final InviteRepository inviteRepository;
	private final InviteProjectGrantRepository grantRepository;
	private final OrgRepository orgRepository;
	private final OrgMemberRepository orgMemberRepository;
	private final ProjectRepository projectRepository;
	private final ProjectMemberRepository projectMemberRepository;
	private final UserService userService;
	private final AccessService accessService;
	private final Mailer mailer;
	private final PublicUrlProperties publicUrl;
	private final PasswordEncoder passwordEncoder;
	private final AuditService auditService;
	private final InviteProperties properties;
	private final Clock clock;

	public InviteService(InviteRepository inviteRepository, InviteProjectGrantRepository grantRepository,
		OrgRepository orgRepository, OrgMemberRepository orgMemberRepository, ProjectRepository projectRepository,
		ProjectMemberRepository projectMemberRepository, UserService userService, AccessService accessService,
		Mailer mailer, PublicUrlProperties publicUrl, PasswordEncoder passwordEncoder, AuditService auditService,
		InviteProperties properties, Clock clock) {
		this.inviteRepository = inviteRepository;
		this.grantRepository = grantRepository;
		this.orgRepository = orgRepository;
		this.orgMemberRepository = orgMemberRepository;
		this.projectRepository = projectRepository;
		this.projectMemberRepository = projectMemberRepository;
		this.userService = userService;
		this.accessService = accessService;
		this.mailer = mailer;
		this.publicUrl = publicUrl;
		this.passwordEncoder = passwordEncoder;
		this.auditService = auditService;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * The result of accepting an invite.
	 *
	 * @param orgId the org that was joined
	 * @param user the member
	 * @param accountCreated whether the invite created the account, in which case the caller starts a session
	 */
	public record Acceptance(UUID orgId, UserRow user, boolean accountCreated) {
	}

	/**
	 * Invites an email to the org and emails the link. An earlier open invite for the same address is revoked.
	 *
	 * @param actorId the acting user
	 * @param orgId the org
	 * @param email the address to invite
	 * @param role the org role to offer
	 * @param projectGrants project roles to give on top; none for admins, who already have every project
	 * @return the new invite
	 * @throws ApiException 404 {@code org_not_found}, 403 {@code forbidden}, 409 {@code invite_already_member},
	 * 404 {@code project_not_found} for a project outside the org, 400 {@code invalid_project_grants}
	 */
	@Transactional
	public InviteResponse createInvite(UUID actorId, UUID orgId, String email, InviteRole role,
		List<ProjectGrantRequest> projectGrants) {
		OrgRole actorRole = accessService.requireOrgPermission(actorId, orgId, OrgPermission.MANAGE_MEMBERS);
		accessService.requireCanManageMember(actorRole, OrgRole.MEMBER, role.toOrgRole());
		String address = email.strip();
		requireNotMember(orgId, address);
		List<ProjectGrantRequest> grants = projectGrants == null ? List.of() : projectGrants;
		requireValidGrants(orgId, role, grants);
		Instant now = clock.instant();
		inviteRepository.revokeOpenOfEmail(orgId, address, now);
		String token = SecureTokens.generate();
		InviteRow invite = inviteRepository.saveAndFlush(new InviteRow(orgId, address, role,
			HashUtils.sha256(token), actorId, now.plus(properties.lifetime()), now));
		for (ProjectGrantRequest grant : grants) {
			grantRepository.save(new InviteProjectGrantRow(new InviteProjectGrantId(invite.getId(), grant.projectId()),
				orgId, grant.role()));
		}
		grantRepository.flush();
		sendMail(invite, token, actorId);
		recordInvite(AuditAction.INVITE_CREATED, actorId, invite);
		return toResponses(List.of(invite)).getFirst();
	}

	/**
	 * Lists the org's open invites, newest first. Expired ones stay listed so they can be resent.
	 *
	 * @param actorId the acting user
	 * @param orgId the org
	 * @return the open invites
	 * @throws ApiException 404 {@code org_not_found}, 403 {@code forbidden}
	 */
	@Transactional(readOnly = true)
	public List<InviteResponse> listInvites(UUID actorId, UUID orgId) {
		accessService.requireOrgPermission(actorId, orgId, OrgPermission.MANAGE_MEMBERS);
		return toResponses(inviteRepository.findAllOpenOfOrg(orgId));
	}

	/**
	 * Revokes an open invite; its link stops working.
	 *
	 * @param actorId the acting user
	 * @param orgId the org
	 * @param inviteId the invite
	 * @throws ApiException 404 {@code org_not_found} or {@code invite_not_found}, 403 {@code forbidden}
	 */
	@Transactional
	public void revokeInvite(UUID actorId, UUID orgId, UUID inviteId) {
		OrgRole actorRole = accessService.requireOrgPermission(actorId, orgId, OrgPermission.MANAGE_MEMBERS);
		InviteRow invite = findOpenInvite(orgId, inviteId);
		accessService.requireCanManageMember(actorRole, OrgRole.MEMBER, invite.getOrgRole().toOrgRole());
		if (inviteRepository.revoke(orgId, inviteId, clock.instant()) == 0) {
			throw inviteNotFound();
		}
		recordInvite(AuditAction.INVITE_REVOKED, actorId, invite);
	}

	/**
	 * Emails the invite again with a new link and a new expiry; the earlier link stops working.
	 *
	 * @param actorId the acting user
	 * @param orgId the org
	 * @param inviteId the invite
	 * @return the invite with its new expiry
	 * @throws ApiException 404 {@code org_not_found} or {@code invite_not_found}, 403 {@code forbidden}, 409
	 * {@code invite_already_member}
	 */
	@Transactional
	public InviteResponse resendInvite(UUID actorId, UUID orgId, UUID inviteId) {
		OrgRole actorRole = accessService.requireOrgPermission(actorId, orgId, OrgPermission.MANAGE_MEMBERS);
		InviteRow invite = findOpenInvite(orgId, inviteId);
		accessService.requireCanManageMember(actorRole, OrgRole.MEMBER, invite.getOrgRole().toOrgRole());
		requireNotMember(orgId, invite.getEmail());
		String token = SecureTokens.generate();
		Instant expiresAt = clock.instant().plus(properties.lifetime());
		if (inviteRepository.reissue(inviteId, HashUtils.sha256(token), expiresAt) == 0) {
			throw inviteNotFound();
		}
		InviteRow reissued = inviteRepository.findById(inviteId).orElseThrow();
		sendMail(reissued, token, actorId);
		return toResponses(List.of(reissued)).getFirst();
	}

	/**
	 * Shows what an invite link is for, so the page can ask for the right details.
	 *
	 * @param token the raw token from the link
	 * @return the org, the inviter and whether the address already has an account
	 * @throws ApiException 400 {@code invalid_token}, 410 {@code token_expired}
	 */
	@Transactional(readOnly = true)
	public InvitePreviewResponse preview(String token) {
		InviteRow invite = findUsableInvite(token);
		OrgRow org = findOrg(invite.getOrgId());
		boolean hasAccount = userService.findByEmail(invite.getEmail()).isPresent();
		return new InvitePreviewResponse(org.getName(), inviterName(invite), invite.getEmail(), invite.getOrgRole(),
			hasAccount);
	}

	/**
	 * Accepts an invite: joins the org with the offered role and project roles. An address without an account gets a
	 * verified one with the chosen password. An address that already has an account must be signed in as it.
	 *
	 * @param token the raw token from the link
	 * @param name the display name for a new account, or {@code null} to use the part of the email before the @
	 * @param password the password for a new account; unused when the account exists
	 * @param signedInUserId the signed-in user, or {@code null} when nobody is
	 * @return what was joined and whether an account was created
	 * @throws ApiException 400 {@code invalid_token} or {@code password_required}, 410 {@code token_expired}, 401
	 * {@code sign_in_required}, 403 {@code wrong_account}, 409 {@code invite_already_member}
	 */
	@Transactional
	public Acceptance accept(String token, String name, String password, UUID signedInUserId) {
		Instant now = clock.instant();
		userService.lockUserCreation();
		InviteRow invite = findUsableInvite(token);
		findOrg(invite.getOrgId());
		requireNotMember(invite.getOrgId(), invite.getEmail());
		Optional<UserRow> existing = userService.findByEmail(invite.getEmail());
		if (existing.isPresent()) {
			requireSignedInAs(existing.get(), signedInUserId);
		} else if (password == null || password.isBlank()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "password_required", "Choose a password");
		}
		if (inviteRepository.markAccepted(invite.getId(), now) == 0) {
			throw invalidToken();
		}
		UserRow user = existing.orElseGet(() -> userService.createVerified(invite.getEmail(),
			passwordEncoder.encode(password), displayName(name, invite.getEmail()), UserRole.USER));
		UUID orgId = invite.getOrgId();
		orgMemberRepository.saveAndFlush(new OrgMemberRow(new OrgMemberId(orgId, user.getId()),
			invite.getOrgRole().toOrgRole(), now));
		applyGrants(invite, user.getId(), now);
		recordInvite(AuditAction.INVITE_ACCEPTED, user.getId(), invite);
		return new Acceptance(orgId, user, existing.isEmpty());
	}

	private void recordInvite(AuditAction action, UUID actorId, InviteRow invite) {
		auditService.record(AuditEvent.of(action).actor(actorId).org(invite.getOrgId())
			.target(AuditTargetType.INVITE, invite.getId()).detail(AuditDetailKey.EMAIL, invite.getEmail())
			.detail(AuditDetailKey.ROLE, invite.getOrgRole()));
	}

	private void applyGrants(InviteRow invite, UUID userId, Instant now) {
		List<InviteProjectGrantRow> grants = grantRepository.findAllOfInvites(List.of(invite.getId()));
		Set<UUID> existingProjects = projectRepository.findAllById(grants.stream().map(
			(grant) -> grant.getId().projectId()).toList()).stream().map(ProjectRow::getId)
			.collect(Collectors.toSet());
		for (InviteProjectGrantRow grant : grants) {
			if (existingProjects.contains(grant.getId().projectId())) {
				projectMemberRepository.save(new ProjectMemberRow(
					new ProjectMemberId(grant.getId().projectId(), userId), invite.getOrgId(), grant.getRole(), now));
			}
		}
		projectMemberRepository.flush();
	}

	private void requireSignedInAs(UserRow account, UUID signedInUserId) {
		if (account.isDisabled()) {
			throw invalidToken();
		}
		if (signedInUserId == null) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "sign_in_required",
				"Sign in as " + account.getEmail() + " to accept this invite");
		}
		if (!signedInUserId.equals(account.getId())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "wrong_account",
				"This invite is for " + account.getEmail() + ". Sign in as that account");
		}
	}

	private void requireNotMember(UUID orgId, String email) {
		if (orgMemberRepository.existsByEmail(orgId, email)) {
			throw new ApiException(HttpStatus.CONFLICT, "invite_already_member",
				email + " is already a member of this organisation");
		}
	}

	private void requireValidGrants(UUID orgId, InviteRole role, List<ProjectGrantRequest> grants) {
		if (grants.isEmpty()) {
			return;
		}
		if (role == InviteRole.ADMIN) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_project_grants",
				"Admins already have access to every project");
		}
		Set<UUID> projectIds = new HashSet<>();
		for (ProjectGrantRequest grant : grants) {
			if (!projectIds.add(grant.projectId())) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_project_grants",
					"Each project can only be listed once");
			}
		}
		Set<UUID> orgProjects = projectRepository.findAllById(projectIds).stream()
			.filter((project) -> project.getOrgId().equals(orgId)).map(ProjectRow::getId).collect(Collectors.toSet());
		if (!orgProjects.containsAll(projectIds)) {
			throw AccessService.projectNotFound();
		}
	}

	private void sendMail(InviteRow invite, String token, UUID inviterId) {
		String inviter = userService.findDisplayNames(List.of(inviterId)).getOrDefault(inviterId, "Someone");
		mailer.send(invite.getEmail(), MailTemplate.INVITE, Map.of("inviter", inviter,
			"org", findOrg(invite.getOrgId()).getName(), "link", publicUrl.link("/accept-invite", "token", token),
			"expiresIn", Durations.describe(properties.lifetime())));
	}

	private List<InviteResponse> toResponses(List<InviteRow> invites) {
		if (invites.isEmpty()) {
			return List.of();
		}
		Instant now = clock.instant();
		Map<UUID, List<InviteProjectGrantRow>> grantsByInvite = grantRepository
			.findAllOfInvites(invites.stream().map(InviteRow::getId).toList()).stream()
			.collect(Collectors.groupingBy((grant) -> grant.getId().inviteId()));
		Map<UUID, String> projectNames = projectRepository.findAllById(grantsByInvite.values().stream()
			.flatMap(List::stream).map((grant) -> grant.getId().projectId()).collect(Collectors.toSet())).stream()
			.collect(Collectors.toMap(ProjectRow::getId, ProjectRow::getName));
		Map<UUID, String> inviterNames = userService.findDisplayNames(invites.stream().map(InviteRow::getInvitedBy)
			.filter((id) -> id != null).collect(Collectors.toSet()));
		return invites.stream().map((invite) -> new InviteResponse(invite.getId(), invite.getEmail(),
			invite.getOrgRole(),
			grantsByInvite.getOrDefault(invite.getId(), List.of()).stream()
				.filter((grant) -> projectNames.containsKey(grant.getId().projectId()))
				.map((grant) -> new ProjectGrantResponse(grant.getId().projectId(),
					projectNames.get(grant.getId().projectId()), grant.getRole())).toList(),
			invite.getInvitedBy() == null ? null : inviterNames.get(invite.getInvitedBy()), invite.getCreatedAt(),
			invite.getExpiresAt(), invite.isExpiredAt(now))).toList();
	}

	private String inviterName(InviteRow invite) {
		return invite.getInvitedBy() == null ? null
			: userService.findDisplayNames(List.of(invite.getInvitedBy())).get(invite.getInvitedBy());
	}

	private InviteRow findUsableInvite(String token) {
		InviteRow invite = inviteRepository.findByTokenHash(HashUtils.sha256(token)).filter(InviteRow::isOpen)
			.orElseThrow(InviteService::invalidToken);
		if (invite.isExpiredAt(clock.instant())) {
			throw new ApiException(HttpStatus.GONE, "token_expired",
				"This invite has expired. Ask for a new one.");
		}
		return invite;
	}

	private InviteRow findOpenInvite(UUID orgId, UUID inviteId) {
		return inviteRepository.findOpenOfOrg(orgId, inviteId).orElseThrow(InviteService::inviteNotFound);
	}

	private OrgRow findOrg(UUID orgId) {
		return orgRepository.findById(orgId).orElseThrow(InviteService::invalidToken);
	}

	private static String displayName(String name, String email) {
		String stripped = name == null ? "" : name.strip();
		return stripped.isEmpty() ? email.substring(0, email.indexOf('@')) : stripped;
	}

	private static ApiException invalidToken() {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_token", "This invite link is not valid");
	}

	private static ApiException inviteNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "invite_not_found", "Invite not found");
	}
}
