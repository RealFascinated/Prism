package cc.fascinated.prism.minecraft.message;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Builds the plugin's chat messages with one shared style. The prefix is added once: to every single-line message
 * and to the first line of a multi-line screen, whose remaining lines are composed without it.
 */
public final class Messages {

	private static final Component PREFIX = Component.text("Prism").style(Style.style(MessageColors.BRAND, TextDecoration.BOLD))
		.append(Component.text(" » ", MessageColors.SEPARATOR));

	/**
	 * Adds the brand prefix to a message body.
	 *
	 * @param body the styled message body
	 * @return the prefixed line
	 */
	public static Component prefixed(Component body) {
		return PREFIX.append(body);
	}

	/**
	 * Builds a success line with a green check.
	 *
	 * @param text the outcome to report
	 * @return the prefixed success line
	 */
	public static Component success(String text) {
		return prefixed(Component.text("✔ ", MessageColors.SUCCESS).append(Component.text(text, MessageColors.SUCCESS)));
	}

	/**
	 * Builds an error line with a red warning mark.
	 *
	 * @param text what went wrong
	 * @return the prefixed error line
	 */
	public static Component error(String text) {
		return prefixed(Component.text("⚠ ", MessageColors.ERROR).append(Component.text(text, MessageColors.ERROR)));
	}

	/**
	 * Builds an error line whose offending value is highlighted in white after the red message.
	 *
	 * @param text what went wrong
	 * @param offendingValue the value to highlight
	 * @return the prefixed error line
	 */
	public static Component error(String text, String offendingValue) {
		return prefixed(Component.text("⚠ ", MessageColors.ERROR)
			.append(Component.text(text, MessageColors.ERROR))
			.append(Component.text(offendingValue, MessageColors.VALUE)));
	}

	/**
	 * Builds a warning line in gold.
	 *
	 * @param text the warning to show
	 * @return the prefixed warning line
	 */
	public static Component warning(String text) {
		return prefixed(Component.text("⚠ ", MessageColors.WARNING).append(Component.text(text, MessageColors.WARNING)));
	}

	/**
	 * Builds a neutral information line.
	 *
	 * @param text the information to show
	 * @return the prefixed information line
	 */
	public static Component info(String text) {
		return prefixed(Component.text(text, MessageColors.TEXT));
	}

	/**
	 * Builds the first line of a multi-line screen.
	 *
	 * @param title the screen title
	 * @return the prefixed line with a bold brand title
	 */
	public static Component header(String title) {
		return prefixed(Component.text(title).style(Style.style(MessageColors.BRAND, TextDecoration.BOLD)));
	}

	/**
	 * Builds a label and value pair without a prefix, for use inside a multi-line screen.
	 *
	 * @param label the gray label
	 * @param value the styled value
	 * @return the label, separator and value
	 */
	public static Component keyValue(String label, Component value) {
		return Component.text(label, MessageColors.TEXT)
			.append(Component.text(": ", MessageColors.SEPARATOR))
			.append(value);
	}

	/**
	 * Builds an unprefixed red problem line for a multi-line screen.
	 *
	 * @param detail the problem text
	 * @return the warning mark and red detail
	 */
	public static Component problem(String detail) {
		return Component.text("⚠ ", MessageColors.ERROR).append(Component.text(detail, MessageColors.ERROR));
	}

	/**
	 * Builds one help-screen entry: a clickable brand command, a dark-gray dash and a gray description. Commands that
	 * take arguments fill the chat bar on click; commands without arguments run on click.
	 *
	 * @param command the command path without the leading slash, such as {@code prism link}
	 * @param description a one-line explanation of what the command does
	 * @param arguments the argument placeholder such as {@code <key>}, or null when the command takes none
	 * @return the styled help line without a prefix
	 */
	public static Component usage(String command, String description, String arguments) {
		String base = "/" + command;
		boolean takesArguments = arguments != null;
		String label = takesArguments ? base + " " + arguments : base;
		ClickEvent click = takesArguments ? ClickEvent.suggestCommand(base + " ") : ClickEvent.runCommand(base);
		Component hover = Component.text(takesArguments ? "Click to fill in " + base : "Click to run " + base, MessageColors.TEXT);
		return Component.text(label, MessageColors.BRAND)
			.clickEvent(click)
			.hoverEvent(HoverEvent.showText(hover))
			.append(Component.text(" - ", MessageColors.SEPARATOR))
			.append(Component.text(description, MessageColors.TEXT));
	}
}
