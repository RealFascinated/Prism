plugins {
	id("prism.minecraft-conventions")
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
