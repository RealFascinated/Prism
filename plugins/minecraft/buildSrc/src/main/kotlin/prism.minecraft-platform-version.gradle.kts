plugins {
	`java-library`
}

/**
 * Generates `cc.fascinated.prism.minecraft.build.PluginVersion` from the project version. Velocity's `@Plugin`
 * annotation needs a compile-time constant, so the version is generated as Java rather than read at runtime.
 */

val generatedSourceDirectory = layout.buildDirectory.dir("generated/sources/pluginVersion/java")
val pluginVersionValue = project.provider { project.version.toString() }

val generatePluginVersion = tasks.register("generatePluginVersion") {
	inputs.property("pluginVersion", pluginVersionValue)
	outputs.dir(generatedSourceDirectory)
	doLast {
		val packageDirectory = generatedSourceDirectory.get().asFile.resolve("cc/fascinated/prism/minecraft/build")
		packageDirectory.mkdirs()
		packageDirectory.resolve("PluginVersion.java").writeText(
			"""
			|package cc.fascinated.prism.minecraft.build;
			|
			|public final class PluginVersion {
			|	public static final String VERSION = "${pluginVersionValue.get()}";
			|}
			|""".trimMargin("|")
		)
	}
}

sourceSets.named("main") {
	java.srcDir(generatePluginVersion)
}

tasks.named("compileJava") {
	dependsOn(generatePluginVersion)
}
