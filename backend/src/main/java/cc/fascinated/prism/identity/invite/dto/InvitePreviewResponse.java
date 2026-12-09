package cc.fascinated.prism.identity.invite.dto;

import cc.fascinated.prism.identity.invite.model.InviteRole;
import io.swagger.v3.oas.annotations.media.Schema;

public record InvitePreviewResponse(
	String orgName,
	@Schema(nullable = true) String invitedByName,
	String email,
	InviteRole orgRole,
	@Schema(description = "True when the address already has an account, so the invitee signs in instead of choosing a password")
	boolean hasAccount) {
}
