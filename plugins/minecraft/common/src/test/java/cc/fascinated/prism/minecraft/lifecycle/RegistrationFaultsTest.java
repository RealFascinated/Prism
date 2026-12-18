package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.minecraft.status.PluginFault;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Checks which message an admin sees for each kind of refused registration.
 */
class RegistrationFaultsTest {

	static Stream<Arguments> refusals() {
		return Stream.of(
			Arguments.of("server_archived", null, null,
				"This server is archived in Prism. Restore it there before it registers again."),
			Arguments.of("server_layer_conflict", null, null,
				"This server ID belongs to a server of the other kind. Delete its server.id line in config.yml to get a new ID."),
			Arguments.of("proxy_link_taken", null, null,
				"Another backend already uses this proxy name. Give this backend a name the proxy does not use yet."),
			Arguments.of("version_conflict", null, null,
				"Prism changed this server while it registered. Check that no other installation uses this server ID."),
			Arguments.of("invalid_registration", "Software must be paper, folia, velocity or bungeecord", null,
				"Prism refused the server registration (invalid_registration): Software must be paper, folia, velocity or bungeecord"),
			Arguments.of("invalid_server_link", null, null,
				"Prism refused the server registration (invalid_server_link)"),
			Arguments.of(null, null, "server refused the registration with status 500 from https://prism.example/api",
				"Prism refused the server registration: server refused the registration with status 500 from https://prism.example/api")
		);
	}

	@ParameterizedTest
	@MethodSource("refusals")
	void testRefusalMessageFollowsTheProblemCode(String problemCode, String problemDetail, String message, String expected) {
		PluginFault fault = RegistrationFaults.refusal(problemCode, problemDetail, message);

		Assertions.assertEquals(PluginFault.Kind.REJECTED, fault.kind());
		Assertions.assertEquals(expected, fault.detail());
	}
}
