package cc.fascinated.prism.client.delivery;

import cc.fascinated.prism.client.PrismError;
import java.time.Instant;

/**
 * The last problem the client met. The message is already free of the API key and of any client address.
 *
 * @param reason what went wrong
 * @param statusCode HTTP status of the failing response, or 0 when there was none
 * @param message human readable detail, capped in length
 * @param occurredAt when the problem was seen
 */
public record DeliveryError(PrismError.Reason reason, int statusCode, String message, Instant occurredAt) {
}
