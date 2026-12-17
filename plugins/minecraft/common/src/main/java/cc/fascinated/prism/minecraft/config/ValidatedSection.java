package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import java.util.List;

/**
 * A section with rules that go beyond its types and ranges, such as URL shape or name length. It runs after its values
 * are read, so it sees the final values and may tidy them (for example, dropping a trailing slash from an address).
 */
public interface ValidatedSection {

	/**
	 * Adds a fault for each value that breaks a rule. A blank value is already reported by {@link Required}, so
	 * implementations skip it.
	 *
	 * @param faults receives one fault per broken rule
	 */
	void validate(List<PluginFault> faults);
}
