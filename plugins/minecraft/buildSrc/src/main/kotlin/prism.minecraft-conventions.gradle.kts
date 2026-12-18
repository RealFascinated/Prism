import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
	`java-library`
	id("com.gradleup.shadow")
}

group = "cc.fascinated.prism"
version = "0.1.1"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

tasks.withType<JavaCompile>().configureEach {
	options.encoding = "UTF-8"
}

tasks.test {
	useJUnitPlatform()
}

dependencyLocking {
	lockAllConfigurations()
}

/**
 * Shades each module's runtime dependencies into its jar. Relocation keeps the shared client's Jackson and
 * generated classes from clashing with copies a server or proxy already loads; server APIs are compile-only and
 * excluded so the jar never carries them. Platform-provided libraries such as Adventure are only relocated by
 * modules that bundle them.
 */
tasks.named<ShadowJar>("shadowJar") {
	relocate("com.fasterxml.jackson", "cc.fascinated.prism.minecraft.libs.jackson")
	relocate("org.openapitools", "cc.fascinated.prism.minecraft.libs.openapitools")
	relocate("jakarta.annotation", "cc.fascinated.prism.minecraft.libs.jakarta.annotation")
	relocate("org.incendo.cloud", "cc.fascinated.prism.minecraft.libs.cloud")
	relocate("org.spongepowered", "cc.fascinated.prism.minecraft.libs.spongepowered")
	relocate("org.snakeyaml", "cc.fascinated.prism.minecraft.libs.snakeyaml")
	relocate("io.leangen.geantyref", "cc.fascinated.prism.minecraft.libs.geantyref")
	mergeServiceFiles()
	dependencies {
		exclude(dependency("io.papermc.paper:.*"))
		exclude(dependency("com.velocitypowered:.*"))
	}
}

tasks.named("assemble") {
	dependsOn("shadowJar")
}
