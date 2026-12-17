package cc.fascinated.prism.minecraft.velocity;

import cc.fascinated.prism.minecraft.support.BridgeIsolation;
import java.io.IOException;
import java.net.URISyntaxException;
import org.junit.jupiter.api.Test;

final class BridgeIsolationTest {

	@Test
	void onlyBridgeClassesLinkToOptionalApis() throws IOException, URISyntaxException {
		BridgeIsolation.check(BedrockDetector.class);
	}
}
