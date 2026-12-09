package cc.fascinated.prism.common.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * The single place API failures become RFC 9457 {@code application/problem+json} responses, each carrying a stable
 * {@code code} extension member. Spring's standard MVC exceptions (404, 405, 415, ...) keep their own problem
 * rendering from {@link ResponseEntityExceptionHandler}; only unexpected failures fall through to a generic 500 that
 * never leaks internals.
 */
@RestControllerAdvice
public class ProblemExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger LOGGER = LoggerFactory.getLogger(ProblemExceptionHandler.class);

	@ExceptionHandler(ApiException.class)
	public ResponseEntity<ProblemDetail> handleApiException(ApiException exception) {
		return problem(exception.getStatus(), exception.getCode(), exception.getMessage());
	}

	/**
	 * Renders any failure no other handler claimed as a 500 without exposing its message or stack trace.
	 *
	 * @param exception the unexpected failure
	 * @return a generic {@code internal_error} problem response
	 */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ProblemDetail> handleUnexpected(Exception exception) {
		LOGGER.error("Unhandled exception", exception);
		return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "An unexpected error occurred");
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
		HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return withCode(exception, exception.getBody(), headers, status, "validation_failed", request);
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException exception,
		HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ProblemDetail body = createProblemDetail(exception, status, "The request body is missing or unreadable",
			null, null, request);
		return withCode(exception, body, headers, status, "unreadable_body", request);
	}

	private ResponseEntity<Object> withCode(Exception exception, ProblemDetail body, HttpHeaders headers, HttpStatusCode status,
		String code, WebRequest request) {
		body.setProperty("code", code);
		return handleExceptionInternal(exception, body, headers, status, request);
	}

	private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty("code", code);
		return ResponseEntity.status(status).body(problem);
	}
}
