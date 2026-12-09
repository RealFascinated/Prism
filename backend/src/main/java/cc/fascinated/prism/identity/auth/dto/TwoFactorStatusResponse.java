package cc.fascinated.prism.identity.auth.dto;

public record TwoFactorStatusResponse(boolean enabled, long recoveryCodesRemaining) {
}
