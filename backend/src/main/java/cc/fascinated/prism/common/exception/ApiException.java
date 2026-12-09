package cc.fascinated.prism.common.exception;

import java.time.Duration;
import org.springframework.http.HttpStatus;

/**
 * A request-level API failure, rendered as RFC 9457 problem+json with a stable machine-readable code.
 */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;
	private final Duration retryAfter;

	public ApiException(HttpStatus status, String code, String detail) {
		this(status, code, detail, (Duration) null);
	}

	/**
	 * Creates a failure the client may retry later.
	 *
	 * @param status the HTTP status
	 * @param code the stable machine-readable code
	 * @param detail the human-readable explanation
	 * @param retryAfter how long the client should wait, sent as {@code Retry-After}; {@code null} for none
	 */
	public ApiException(HttpStatus status, String code, String detail, Duration retryAfter) {
		super(detail);
		this.status = status;
		this.code = code;
		this.retryAfter = retryAfter;
	}

	public ApiException(HttpStatus status, String code, String detail, Throwable cause) {
		super(detail, cause);
		this.status = status;
		this.code = code;
		this.retryAfter = null;
	}

	public HttpStatus getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}

	public Duration getRetryAfter() {
		return retryAfter;
	}
}
