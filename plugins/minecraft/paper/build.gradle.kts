import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import net.minecrell.pluginyml.bukkit.BukkitPluginDescription

plugins {
	id("prism.minecraft-conventions")
	alias(libs.plugins.bukkit.plugin.yml)
}

bukkit {
	name = "Prism"
	main = "cc.fascinated.prism.minecraft.paper.PrismPlugin"
	apiVersion = "1.21.11"
	foliaSupported = true
	softDepend = listOf("floodgate", "Geyser-Spigot", "ViaVersion", "Votifier")
	load = BukkitPluginDescription.PluginLoadOrder.STARTUP
	description = "Sends player joins and server status to Prism."
	permissions {
		register("prism.admin") {
			description = "Reloads Prism and receives its admin notices."
			default = BukkitPluginDescription.Permission.Default.OP
		}
	}
}

/**
 * Folia-only entry point. It compiles against the Paper API like the main source set, but in its own
 * source set so Folia-specific scheduling never leaks into the classes Paper loads.
 */
val folia = sourceSets.create("folia") {
	compileClasspath += sourceSets.main.get().output
	runtimeClasspath += sourceSets.main.get().output
}

dependencies {
	implementation(libs.cloud.paper)
	implementation(project(":common"))
	implementation(libs.prism.client)
	implementation(libs.configurate.yaml)
	compileOnly(libs.paper.api)
	compileOnly(libs.floodgate.api)
	compileOnly(libs.geyser.api)
	compileOnly(libs.viaversion.api)
	compileOnly(libs.nuvotifier.api)
	compileOnly(libs.nuvotifier.bukkit)
	add(folia.implementationConfigurationName, project(":common"))
	add(folia.compileOnlyConfigurationName, libs.folia.api)
	testImplementation(testFixtures(project(":common")))
	testImplementation(libs.paper.api)
	testImplementation(libs.mockbukkit)
	testImplementation(platform(libs.junit.bom))
	testImplementation(libs.junit.jupiter)
	testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.named<ShadowJar>("shadowJar") {
	from(folia.output)
	// Without this attribute Paper copies the plugin into plugins/.paper-remapped and runs that copy instead.
	manifest {
		attributes("paperweight-mappings-namespace" to "mojang")
	}
}
