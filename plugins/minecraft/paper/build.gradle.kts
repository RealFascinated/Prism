import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
	id("prism.minecraft-conventions")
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
	implementation(project(":common"))
	compileOnly(libs.paper.api)
	add(folia.implementationConfigurationName, project(":common"))
	add(folia.compileOnlyConfigurationName, libs.paper.api)
}

tasks.named<ShadowJar>("shadowJar") {
	from(folia.output)
}
