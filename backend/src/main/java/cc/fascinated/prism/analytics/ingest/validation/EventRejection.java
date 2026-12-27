package cc.fascinated.prism.analytics.ingest.validation;

/**
 * Thrown internally by the validator to abort one event with a rejection code.
 */
public final class EventRejection extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final RejectionCode code;

	public EventRejection(RejectionCode code, String message) {
		super(message, null, false, false);
		this.code = code;
	}

	public RejectionCode getCode() {
		return code;
	}
}
