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
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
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

	@Test
	void rendersApiExceptionWithItsStatusAndCode() throws Exception {
		mockMvc.perform(post("/api-exception"))
			.andExpect(status().isConflict())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("duplicate"))
			.andExpect(jsonPath("$.detail").value("Already there"));
	}

	@Test
	void rendersBeanValidationFailureAsValidationFailed() throws Exception {
		mockMvc.perform(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("validation_failed"));
	}

	@Test
	void rendersMalformedBodyAsUnreadableBody() throws Exception {
		mockMvc.perform(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{not json"))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("unreadable_body"))
			.andExpect(jsonPath("$.detail").value("The request body is missing or unreadable"));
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

	@Test
	void rendersBadPathValueAsInvalidParameter() throws Exception {
		mockMvc.perform(get("/items/not-a-uuid"))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("invalid_parameter"));
	}

	@Test
	void rendersWrongMethodAsMethodNotAllowed() throws Exception {
		mockMvc.perform(get("/api-exception"))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("method_not_allowed"));
	}

	@Test
	void rendersWrongContentTypeAsUnsupportedMediaType() throws Exception {
		mockMvc.perform(post("/validated").contentType(MediaType.TEXT_PLAIN).content("x"))
			.andExpect(status().isUnsupportedMediaType())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("unsupported_media_type"));
	}

	@Test
	void rendersUnacceptableResponseTypeAsNotAcceptable() throws Exception {
		mockMvc.perform(get("/items/" + UUID.randomUUID()).accept(MediaType.APPLICATION_XML))
			.andExpect(status().isNotAcceptable())
			.andExpect(jsonPath("$.code").value("not_acceptable"));
	}

	@Test
	void rendersMissingPartAsMissingPart() throws Exception {
		mockMvc.perform(multipart("/upload").file("other", new byte[] {1}))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("missing_part"));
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
