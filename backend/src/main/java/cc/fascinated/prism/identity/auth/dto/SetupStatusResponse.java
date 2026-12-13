package cc.fascinated.prism.identity.auth.dto;

/**
 * Tells the sign-in page whether the first-run setup is still open.
 *
 * @param setupRequired true while no user exists and the first-run setup is still open
 */
public record SetupStatusResponse(boolean setupRequired) {
}
