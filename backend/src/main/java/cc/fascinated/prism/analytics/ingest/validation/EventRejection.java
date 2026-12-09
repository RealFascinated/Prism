package cc.fascinated.prism.analytics.ingest.validation;

/**
 * Thrown internally by the validator to abort one event with a rejection code.
 */
final class EventRejection extends RuntimeException {

	private final RejectionCode code;

	EventRejection(RejectionCode code, String message) {
		super(message, null, false, false);
		this.code = code;
	}

	RejectionCode getCode() {
		return code;
	}
}
