plugins {
	id("prism.minecraft-conventions")
}

dependencies {
	implementation(libs.prism.client)
	implementation(libs.configurate.yaml)
	testImplementation(platform(libs.junit.bom))
	testImplementation(libs.junit.jupiter)
	testRuntimeOnly(libs.junit.platform.launcher)
}
