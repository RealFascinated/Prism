package cc.fascinated.prism.common.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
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
		ResponseEntity<ProblemDetail> response = problem(exception.getStatus(), exception.getCode(),
			exception.getMessage());
		if (exception.getRetryAfter() == null) {
			return response;
		}
		long seconds = Math.max(1, (exception.getRetryAfter().toMillis() + 999) / 1000);
		return ResponseEntity.status(exception.getStatus()).header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
			.body(response.getBody());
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
		return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "Something went wrong. Try again later");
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

	/**
	 * Maps a multipart upload above the server's size limit to the same code as an oversized image, since the project
	 * icon is the only upload the API accepts.
	 */
	@Override
	protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException exception,
		HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ProblemDetail body = createProblemDetail(exception, status, "The image is too large", null, null, request);
		return withCode(exception, body, headers, status, "icon_too_large", request);
	}

	/**
	 * Gives every problem body Spring renders on its own (bad path value, unsupported method or media type, missing
	 * part, unknown route, ...) a stable {@code code}, unless a handler above already set one.
	 */
	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
		HttpStatusCode status, WebRequest request) {
		ResponseEntity<Object> response = super.handleExceptionInternal(exception, body, headers, status, request);
		if (response != null && response.getBody() instanceof ProblemDetail problem
			&& (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
			problem.setProperty("code", codeFor(exception, status));
		}
		return response;
	}

	private static String codeFor(Exception exception, HttpStatusCode status) {
		return switch (exception) {
			case MethodArgumentTypeMismatchException ignored -> "invalid_parameter";
			case TypeMismatchException ignored -> "invalid_parameter";
			case MissingServletRequestParameterException ignored -> "missing_parameter";
			case MissingServletRequestPartException ignored -> "missing_part";
			case HttpRequestMethodNotSupportedException ignored -> "method_not_allowed";
			case HttpMediaTypeNotSupportedException ignored -> "unsupported_media_type";
			case HttpMediaTypeNotAcceptableException ignored -> "not_acceptable";
			case NoResourceFoundException ignored -> "not_found";
			case NoHandlerFoundException ignored -> "not_found";
			case HandlerMethodValidationException ignored -> "validation_failed";
			default -> defaultCode(status);
		};
	}

	/**
	 * Picks the code for a Spring exception this class does not name, from its status alone: a server error is
	 * {@code internal_error}, a 404 is {@code not_found} and any other client error is {@code bad_request}.
	 *
	 * @param status the status Spring resolved for the exception
	 * @return the code for that status
	 */
	private static String defaultCode(HttpStatusCode status) {
		if (status.is5xxServerError()) {
			return "internal_error";
		}
		return status.value() == 404 ? "not_found" : "bad_request";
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
