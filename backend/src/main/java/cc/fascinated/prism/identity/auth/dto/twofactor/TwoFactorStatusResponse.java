package cc.fascinated.prism.identity.auth.dto.twofactor;

public record TwoFactorStatusResponse(boolean enabled, long recoveryCodesRemaining) {
}
