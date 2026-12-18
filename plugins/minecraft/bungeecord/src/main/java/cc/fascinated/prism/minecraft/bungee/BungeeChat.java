package cc.fascinated.prism.minecraft.bungee;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.chat.BaseComponent;

/**
 * Sends Adventure components to BungeeCord senders with their colours, hover tooltips and click actions intact.
 * BungeeCord's own component types are used because the module does not bundle Adventure's legacy serializer.
 */
public final class BungeeChat {

	/**
	 * Sends a styled message to a BungeeCord sender.
	 *
	 * @param sender where the message goes
	 * @param message the component to render
	 */
	public static void send(CommandSender sender, Component message) {
		sender.sendMessage(toBungee(message));
	}

	private static BaseComponent[] toBungee(Component component) {
		List<StyledRun> runs = new ArrayList<>();
		collect(component, Style.empty(), runs);
		net.md_5.bungee.api.chat.TextComponent root = new net.md_5.bungee.api.chat.TextComponent();
		for (StyledRun run : runs) {
			net.md_5.bungee.api.chat.TextComponent part = new net.md_5.bungee.api.chat.TextComponent(run.text());
			applyStyle(part, run.style());
			root.addExtra(part);
		}
		return new BaseComponent[] {root};
	}

	private static void collect(Component component, Style inherited, List<StyledRun> runs) {
		Style style = merge(inherited, component.style());
		String content = component instanceof TextComponent textComponent ? textComponent.content() : "";
		if (!content.isEmpty()) {
			runs.add(new StyledRun(content, style));
		}
		for (Component child : component.children()) {
			collect(child, style, runs);
		}
	}

	private static Style merge(Style parent, Style child) {
		Style.Builder builder = Style.style();
		TextColor color = child.color() != null ? child.color() : parent.color();
		if (color != null) {
			builder.color(color);
		}
		if (child.font() != null) {
			builder.font(child.font());
		} else if (parent.font() != null) {
			builder.font(parent.font());
		}
		for (TextDecoration decoration : TextDecoration.values()) {
			TextDecoration.State state = child.decoration(decoration);
			if (state == TextDecoration.State.NOT_SET) {
				state = parent.decoration(decoration);
			}
			if (state != TextDecoration.State.NOT_SET) {
				builder.decoration(decoration, state);
			}
		}
		if (child.clickEvent() != null) {
			builder.clickEvent(child.clickEvent());
		} else if (parent.clickEvent() != null) {
			builder.clickEvent(parent.clickEvent());
		}
		if (child.hoverEvent() != null) {
			builder.hoverEvent(child.hoverEvent());
		} else if (parent.hoverEvent() != null) {
			builder.hoverEvent(parent.hoverEvent());
		}
		if (child.insertion() != null) {
			builder.insertion(child.insertion());
		} else if (parent.insertion() != null) {
			builder.insertion(parent.insertion());
		}
		return builder.build();
	}

	private static void applyStyle(net.md_5.bungee.api.chat.TextComponent part, Style style) {
		if (style.color() != null) {
			part.setColor(ChatColor.of(String.format("#%06x", style.color().value())));
		}
		part.setBold(setting(style.decoration(TextDecoration.BOLD)));
		part.setItalic(setting(style.decoration(TextDecoration.ITALIC)));
		part.setUnderlined(setting(style.decoration(TextDecoration.UNDERLINED)));
		part.setStrikethrough(setting(style.decoration(TextDecoration.STRIKETHROUGH)));
		part.setObfuscated(setting(style.decoration(TextDecoration.OBFUSCATED)));
		if (style.font() != null) {
			part.setFont(style.font().asString());
		}
		if (style.insertion() != null) {
			part.setInsertion(style.insertion());
		}
		ClickEvent click = style.clickEvent();
		if (click != null) {
			net.md_5.bungee.api.chat.ClickEvent.Action action = clickAction(click.action());
			if (action != null) {
				part.setClickEvent(new net.md_5.bungee.api.chat.ClickEvent(action, click.value()));
			}
		}
		HoverEvent<?> hover = style.hoverEvent();
		if (hover != null && hover.action() == HoverEvent.Action.SHOW_TEXT && hover.value() instanceof Component hoverText) {
			part.setHoverEvent(new net.md_5.bungee.api.chat.HoverEvent(
				net.md_5.bungee.api.chat.HoverEvent.Action.SHOW_TEXT, toBungee(hoverText)));
		}
	}

	private static Boolean setting(TextDecoration.State state) {
		return switch (state) {
			case TRUE -> Boolean.TRUE;
			case FALSE -> Boolean.FALSE;
			case NOT_SET -> null;
		};
	}

	private static net.md_5.bungee.api.chat.ClickEvent.Action clickAction(ClickEvent.Action action) {
		return switch (action) {
			case RUN_COMMAND -> net.md_5.bungee.api.chat.ClickEvent.Action.RUN_COMMAND;
			case SUGGEST_COMMAND -> net.md_5.bungee.api.chat.ClickEvent.Action.SUGGEST_COMMAND;
			case OPEN_URL -> net.md_5.bungee.api.chat.ClickEvent.Action.OPEN_URL;
			case CHANGE_PAGE -> net.md_5.bungee.api.chat.ClickEvent.Action.CHANGE_PAGE;
			case COPY_TO_CLIPBOARD -> net.md_5.bungee.api.chat.ClickEvent.Action.COPY_TO_CLIPBOARD;
			default -> null;
		};
	}

	private record StyledRun(String text, Style style) {
	}
}
