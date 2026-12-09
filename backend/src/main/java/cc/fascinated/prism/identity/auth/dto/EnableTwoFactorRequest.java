package cc.fascinated.prism.identity.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EnableTwoFactorRequest(@NotBlank @Size(max = 16) String code) {
}
