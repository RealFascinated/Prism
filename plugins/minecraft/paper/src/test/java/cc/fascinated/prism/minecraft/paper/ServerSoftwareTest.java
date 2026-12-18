package cc.fascinated.prism.minecraft.paper;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Checks that the Folia marker class decides the software name reported to Prism.
 */
final class ServerSoftwareTest {

	@Test
	void testMarkerPresentReportsFolia() {
		Assertions.assertEquals("folia", ServerSoftware.name((className) -> ServerSoftware.FOLIA_MARKER.equals(className)));
	}

	@Test
	void testMarkerAbsentReportsPaper() {
		Assertions.assertEquals("paper", ServerSoftware.name((className) -> !ServerSoftware.FOLIA_MARKER.equals(className)));
	}
}
