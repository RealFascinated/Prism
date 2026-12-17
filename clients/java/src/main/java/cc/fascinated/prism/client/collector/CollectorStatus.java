package cc.fascinated.prism.client.collector;

import java.time.Instant;

/**
 * The state of one registered collector, as of the call to {@link CollectorScheduler#statuses()}.
 *
 * @param name the name the collector was registered under
 * @param enabled whether the collector runs
 * @param lastSuccessAt when a round last published, or null
 * @param lastFailureAt when a round last failed, or null
 * @param lastFailure a short description of the last failure with no stack trace or secrets, or null
 */
public record CollectorStatus(String name, boolean enabled, Instant lastSuccessAt, Instant lastFailureAt, String lastFailure) {
}
