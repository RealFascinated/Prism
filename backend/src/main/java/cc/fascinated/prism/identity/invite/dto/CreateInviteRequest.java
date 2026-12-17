package cc.fascinated.prism.identity.invite.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.identity.invite.model.InviteRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateInviteRequest(
	@NotBlank @Email @Size(max = 254) String email,
	@NotNull InviteRole orgRole,
	@OptionalProperty @Size(max = 50) List<@Valid @NotNull ProjectGrantRequest> projectGrants) {
}
