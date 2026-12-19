import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
	id("prism.minecraft-conventions")
	id("prism.minecraft-platform-version")
}

dependencies {
	implementation(project(":common"))
	implementation(libs.prism.client)
	implementation(libs.cloud.bungee)
	implementation(libs.adventure.api)
	implementation(libs.adventure.plain)
	compileOnly(libs.bungeecord.api)
	compileOnly(libs.floodgate.api)
	compileOnly(libs.geyser.api)
	testImplementation(testFixtures(project(":common")))
	testImplementation(libs.bungeecord.api)
	testImplementation(platform(libs.junit.bom))
	testImplementation(libs.junit.jupiter)
	testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.named<ProcessResources>("processResources") {
	filesMatching("bungee.yml") {
		expand("version" to project.version)
	}
}

tasks.named<ShadowJar>("shadowJar") {
	relocate("net.kyori", "cc.fascinated.prism.minecraft.libs.kyori")
}
