package cc.fascinated.prism.identity.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegenerateRecoveryCodesRequest(
	@NotBlank @Size(max = 128) String password,
	@NotBlank @Size(max = 16) String code) {
}
