package cc.fascinated.prism.identity.auth.dto;

public record TwoFactorSetupResponse(String secret, String otpauthUri) {
}
