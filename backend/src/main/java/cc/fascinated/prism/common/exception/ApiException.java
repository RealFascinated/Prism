package cc.fascinated.prism.common.exception;

import java.time.Duration;
import org.springframework.http.HttpStatus;

/**
 * A request-level API failure, rendered as RFC 9457 problem+json with a stable machine-readable code.
 */
public class ApiException extends RuntimeException {

	private static final long serialVersionUID = 1L;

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

	private ApiException(HttpStatus status, String code, String detail, Duration retryAfter, Throwable cause) {
		super(detail, cause);
		this.status = status;
		this.code = code;
		this.retryAfter = retryAfter;
	}

	/**
	 * Creates the {@code 503 server_busy} failure for work turned away because a bounded resource is full, with a
	 * one second {@code Retry-After}.
	 *
	 * @param cause what ran out, or {@code null}
	 * @return the failure to throw
	 */
	public static ApiException serverBusy(Throwable cause) {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "server_busy",
			"The server is busy. Try again in a moment.", Duration.ofSeconds(1), cause);
	}

	/**
	 * Creates the {@code 409 version_conflict} failure for a write whose target changed since the caller read it.
	 *
	 * @param noun what changed, as the caller names it, such as {@code server}
	 * @return the failure to throw
	 */
	public static ApiException versionConflict(String noun) {
		return new ApiException(HttpStatus.CONFLICT, "version_conflict",
			"The " + noun + " changed since it was read. Reload it and try again");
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
