package cc.fascinated.prism.common.exception;

import org.springframework.http.HttpStatus;

/**
 * A request-level API failure, rendered as RFC 9457 problem+json with a stable machine-readable code.
 */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;

	public ApiException(HttpStatus status, String code, String detail) {
		super(detail);
		this.status = status;
		this.code = code;
	}

	public ApiException(HttpStatus status, String code, String detail, Throwable cause) {
		super(detail, cause);
		this.status = status;
		this.code = code;
	}

	public HttpStatus getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}
}
