plugins {
	id("prism.minecraft-conventions")
	id("prism.minecraft-platform-version")
}

dependencies {
	implementation(project(":common"))
	implementation(libs.prism.client)
	implementation(libs.cloud.velocity)
	compileOnly(libs.velocity.api)
	compileOnly(libs.floodgate.api)
	compileOnly(libs.geyser.api)
	annotationProcessor(libs.velocity.api)
	testImplementation(testFixtures(project(":common")))
	testImplementation(libs.velocity.api)
	testImplementation(platform(libs.junit.bom))
	testImplementation(libs.junit.jupiter)
	testRuntimeOnly(libs.junit.platform.launcher)
}
