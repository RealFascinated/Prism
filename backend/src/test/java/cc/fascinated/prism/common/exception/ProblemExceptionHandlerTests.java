package cc.fascinated.prism.common.exception;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.stream.Stream;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

class ProblemExceptionHandlerTests {

	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.standaloneSetup(new FailingController())
			.setControllerAdvice(new ProblemExceptionHandler()).build();
	}

	static Stream<Arguments> frameworkFailures() {
		return Stream.of(
			Arguments.of(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"),
				HttpStatus.BAD_REQUEST, "validation_failed"),
			Arguments.of(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{not json"),
				HttpStatus.BAD_REQUEST, "unreadable_body"),
			Arguments.of(get("/items/not-a-uuid"), HttpStatus.BAD_REQUEST, "invalid_parameter"),
			Arguments.of(get("/api-exception"), HttpStatus.METHOD_NOT_ALLOWED, "method_not_allowed"),
			Arguments.of(post("/validated").contentType(MediaType.TEXT_PLAIN).content("x"),
				HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_media_type"),
			Arguments.of(get("/items/" + UUID.randomUUID()).accept(MediaType.APPLICATION_XML),
				HttpStatus.NOT_ACCEPTABLE, "not_acceptable"),
			Arguments.of(multipart("/upload").file("other", new byte[] {1}), HttpStatus.BAD_REQUEST, "missing_part"));
	}

	@Test
	void rendersApiExceptionWithItsStatusAndCode() throws Exception {
		mockMvc.perform(post("/api-exception"))
			.andExpect(status().isConflict())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("duplicate"))
			.andExpect(jsonPath("$.detail").value("Already there"));
	}

	@ParameterizedTest(name = "{2}")
	@MethodSource("frameworkFailures")
	void frameworkExceptionsMapToTheirStableCode(RequestBuilder request, HttpStatus status,
		String code) throws Exception {
		mockMvc.perform(request)
			.andExpect(status().is(status.value()))
			.andExpect(jsonPath("$.code").value(code));
	}

	@Test
	void rendersUnexpectedFailureAsInternalErrorWithoutLeakingDetails() throws Exception {
		mockMvc.perform(post("/boom"))
			.andExpect(status().is(HttpStatus.INTERNAL_SERVER_ERROR.value()))
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("internal_error"))
			.andExpect(jsonPath("$.detail").value("Something went wrong. Try again later"))
			.andExpect(content().string(not(containsString("secret database password"))))
			.andExpect(content().string(not(containsString("IllegalStateException"))));
	}

	@RestController
	static class FailingController {

		@GetMapping(value = "/items/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
		String item(@PathVariable UUID id) {
			return "{}";
		}

		@PostMapping("/upload")
		void upload(@RequestPart("file") MultipartFile file) {
		}

		record Payload(@NotBlank String name) {
		}

		@PostMapping("/api-exception")
		void apiException() {
			throw new ApiException(HttpStatus.CONFLICT, "duplicate", "Already there");
		}

		@PostMapping("/validated")
		void validated(@Valid @RequestBody Payload payload) {
		}

		@PostMapping("/boom")
		void boom() {
			throw new IllegalStateException("secret database password");
		}
	}
}
