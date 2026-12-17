plugins {
	id("prism.minecraft-conventions")
}

dependencies {
	implementation(libs.prism.client)
	testImplementation(platform(libs.junit.bom))
	testImplementation(libs.junit.jupiter)
	testRuntimeOnly(libs.junit.platform.launcher)
}
