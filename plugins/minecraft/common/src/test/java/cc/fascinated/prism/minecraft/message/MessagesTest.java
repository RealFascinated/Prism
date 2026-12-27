package cc.fascinated.prism.minecraft.message;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class MessagesTest {

	@Test
	void regressionPrefixBoldDoesNotReachTheBody() {
		Component message = Messages.error("Broken.");

		Assertions.assertNotEquals(TextDecoration.State.TRUE, message.decoration(TextDecoration.BOLD));
	}
}
