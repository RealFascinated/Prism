package cc.fascinated.prism.minecraft.entry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProxyLinkMessageTest {

	@Test
	void changingTheProxyIdOrBackendNameBreaksTheSignature() {
		UUID proxyId = UUID.fromString("0195f0a4-0000-7000-8000-0000000000aa");
		UUID otherProxyId = UUID.fromString("0195f0a4-0000-7000-8000-0000000000bb");
		ProxyLinkMessage link = ProxyLinkMessage.signed(proxyId, "survival", "secret-key");

		assertTrue(ProxyLinkMessage.decode(link.encode()).signedWith("secret-key"));
		assertFalse(new ProxyLinkMessage(otherProxyId, "survival", link.signature()).signedWith("secret-key"));
		assertFalse(new ProxyLinkMessage(proxyId, "lobby", link.signature()).signedWith("secret-key"));
	}
}
