package cc.fascinated.prism.common.exception;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the RFC 9457 {@code application/problem+json} body with a stable {@code code} from the filters that answer
 * before the MVC exception handler runs. The body goes through a {@link JsonMapper} so a detail holding quotes or
 * control characters stays valid JSON, which hand-concatenated output could not guarantee.
 */
public final class ProblemWriter {

	/**
	 * Sets the status and problem content type on the response and writes the body.
	 *
	 * @param response the response to write to
	 * @param jsonMapper serialises the body
	 * @param status the status to set, and the one reported in the body
	 * @param code the stable machine-readable failure code
	 * @param detail a short explanation for the caller
	 * @throws IOException if the response writer fails
	 */
	public static void write(HttpServletResponse response, JsonMapper jsonMapper, HttpStatus status, String code,
		String detail) throws IOException {
		Map<String, Object> problem = new LinkedHashMap<>();
		problem.put("type", "about:blank");
		problem.put("title", status.getReasonPhrase());
		problem.put("status", status.value());
		problem.put("detail", detail);
		problem.put("code", code);
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.getWriter().write(jsonMapper.writeValueAsString(problem));
	}
}
