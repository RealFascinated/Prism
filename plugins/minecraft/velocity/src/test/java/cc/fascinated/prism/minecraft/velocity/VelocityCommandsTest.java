package cc.fascinated.prism.minecraft.velocity;

import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import cc.fascinated.prism.minecraft.velocity.command.VelocityCommands;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.Command;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.EventManager;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.ProxyServer;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class VelocityCommandsTest {

	private PluginHarness harness;
	private List<Registration> registrations;
	private CommandDispatcher<CommandSource> dispatcher;

	@BeforeEach
	void setUp() {
		harness = new PluginHarness();
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));
		registrations = new ArrayList<>();
		ProxyServer proxy = fake(ProxyServer.class, (proxyObject, method, args) -> switch (method.getName()) {
			case "getEventManager" -> fake(EventManager.class, (eventObject, eventMethod, eventArgs) -> null);
			case "getCommandManager" -> fake(CommandManager.class, commandManagerHandler());
			default -> null;
		});
		PluginContainer plugin = fake(PluginContainer.class, (pluginObject, method, args) -> null);

		VelocityCommands.register(plugin, proxy, harness.runtime, PrismVelocity.COMMAND_NAME);

		Assertions.assertEquals(1, registrations.size());
		dispatcher = new CommandDispatcher<>();
		dispatcher.getRoot().addChild(((BrigadierCommand) registrations.get(0).command()).getNode());
	}

	@Test
	void testOnlyPrismvIsRegisteredAsTheRootWord() {
		Assertions.assertEquals(PrismVelocity.COMMAND_NAME, ((BrigadierCommand) registrations.get(0).command()).getNode().getLiteral());
		Assertions.assertTrue(registrations.get(0).meta().getAliases().isEmpty());
	}

	@Test
	void testPrismvStatusAnswersThePlayer() throws CommandSyntaxException {
		FakeSource player = new FakeSource(false);

		dispatcher.execute("prismv status", player.source());

		Assertions.assertTrue(player.replies.contains("Server: Survival"), player.replies.toString());
	}

	@Test
	void testPrismStatusIsUnknownOnVelocity() {
		FakeSource player = new FakeSource(false);

		Assertions.assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("prism status", player.source()));
		Assertions.assertTrue(player.replies.isEmpty());
	}

	@Test
	void testAdminUsageNamesPrismv() throws CommandSyntaxException {
		FakeSource admin = new FakeSource(true);

		dispatcher.execute("prismv", admin.source());

		Assertions.assertEquals(List.of("Usage: /prismv status|reload"), admin.replies);
	}

	private InvocationHandler commandManagerHandler() {
		return (commandManager, method, args) -> switch (method.getName()) {
			case "metaBuilder" -> fake(CommandMeta.Builder.class, metaBuilderHandler());
			case "register" -> {
				if (args.length == 2) {
					registrations.add(new Registration((CommandMeta) args[0], (Command) args[1]));
				}
				yield null;
			}
			default -> null;
		};
	}

	private static InvocationHandler metaBuilderHandler() {
		List<String> aliases = new ArrayList<>();
		CommandMeta meta = fake(CommandMeta.class, (metaObject, method, args) -> "getAliases".equals(method.getName()) ? aliases : null);
		return (builder, method, args) -> switch (method.getName()) {
			case "aliases" -> {
				aliases.addAll(List.of((String[]) args[0]));
				yield builder;
			}
			case "build" -> meta;
			default -> builder;
		};
	}

	/**
	 * Builds a dynamic proxy for a Velocity API interface the test does not implement. Object methods keep identity
	 * semantics so the proxy can sit in collections and be printed.
	 *
	 * @param <T> the interface being faked
	 * @param type the interface to fake
	 * @param handler answers every interface method the test cares about
	 * @return the proxy
	 */
	private static <T> T fake(Class<T> type, InvocationHandler handler) {
		return type.cast(Proxy.newProxyInstance(VelocityCommandsTest.class.getClassLoader(), new Class<?>[] {type},
			(proxy, method, args) -> switch (method.getName()) {
				case "hashCode" -> System.identityHashCode(proxy);
				case "equals" -> proxy == args[0];
				case "toString" -> type.getSimpleName() + " test fake";
				default -> handler.invoke(proxy, method, args);
			}));
	}

	private record Registration(CommandMeta meta, Command command) {
	}

	private static final class FakeSource {

		private final List<String> replies = new ArrayList<>();
		private final boolean admin;
		private final CommandSource source;

		private FakeSource(boolean admin) {
			this.admin = admin;
			this.source = fake(CommandSource.class, this::handle);
		}

		private CommandSource source() {
			return source;
		}

		private Object handle(Object proxy, Method method, Object[] args) {
			return switch (method.getName()) {
				case "sendMessage" -> {
					if (args[0] instanceof Component message) {
						replies.add(PlainTextComponentSerializer.plainText().serialize(message));
					}
					yield null;
				}
				case "hasPermission" -> admin && PrismCommands.ADMIN_PERMISSION.equals(args[0]);
				default -> null;
			};
		}
	}
}
