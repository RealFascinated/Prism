package cc.fascinated.prism.identity.auth.dto;

/**
 * @param setupRequired true while no user exists and the first-run setup is still open
 */
public record SetupStatusResponse(boolean setupRequired) {
}
