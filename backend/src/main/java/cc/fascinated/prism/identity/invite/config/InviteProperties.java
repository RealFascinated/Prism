package cc.fascinated.prism.identity.invite.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Invite settings, bound from {@code prism.invite}.
 *
 * @param lifetime how long an invite link stays valid after it is sent or resent
 */
@ConfigurationProperties("prism.invite")
public record InviteProperties(@DefaultValue("7d") Duration lifetime) {
}
