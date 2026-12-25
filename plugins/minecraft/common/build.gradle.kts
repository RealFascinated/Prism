plugins {
	id("prism.minecraft-conventions")
	`java-test-fixtures`
}

dependencies {
	implementation(libs.cloud.core)
	implementation(libs.prism.client)
	implementation(libs.configurate.yaml)
	compileOnly(libs.adventure.api)
	compileOnly(libs.adventure.plain)
	compileOnly(libs.floodgate.api)
	compileOnly(libs.geyser.api)
	testFixturesApi(libs.prism.client)
	testFixturesApi(libs.adventure.api)
	testFixturesImplementation(libs.adventure.plain)
	testImplementation(libs.adventure.plain)
	testImplementation(platform(libs.junit.bom))
	testImplementation(libs.junit.jupiter)
	testRuntimeOnly(libs.junit.platform.launcher)
}
