package cc.fascinated.prism.platform.mail;

import java.io.Serializable;

/**
 * One email waiting to be sent, stored as the data of a db-scheduler task until it is delivered. The variables can
 * contain a raw emailed token, so they are only stored encrypted by {@link MailPayloadCipher}.
 *
 * @param to recipient address
 * @param template which email to send
 * @param encryptedVariables the template placeholder values, encrypted
 */
public record EmailJob(String to, MailTemplate template, byte[] encryptedVariables) implements Serializable {
}
