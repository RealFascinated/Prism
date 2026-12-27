package cc.fascinated.prism.identity.auth.dto.twofactor;

public record TwoFactorSetupResponse(String secret, String otpauthUri) {
}
