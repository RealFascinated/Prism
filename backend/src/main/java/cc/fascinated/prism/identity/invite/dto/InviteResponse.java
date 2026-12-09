package cc.fascinated.prism.identity.invite.dto;

import cc.fascinated.prism.identity.invite.model.InviteRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record InviteResponse(
	UUID id,
	String email,
	InviteRole orgRole,
	List<ProjectGrantResponse> projectGrants,
	@Schema(nullable = true) String invitedByName,
	Instant createdAt,
	Instant expiresAt,
	boolean expired) {
}
