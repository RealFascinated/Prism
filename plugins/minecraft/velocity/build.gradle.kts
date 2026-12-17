plugins {
	id("prism.minecraft-conventions")
}

dependencies {
	implementation(project(":common"))
	compileOnly(libs.velocity.api)
	annotationProcessor(libs.velocity.api)
}
