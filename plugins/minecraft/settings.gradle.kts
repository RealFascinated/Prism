pluginManagement {
	repositories {
		gradlePluginPortal()
		maven("https://repo.papermc.io/repository/maven-public/")
	}
}

dependencyResolutionManagement {
	repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
	repositories {
		mavenCentral()
		maven("https://repo.papermc.io/repository/maven-public/")
	}
}

rootProject.name = "prism-minecraft"

includeBuild("../../clients/java")

include("common", "paper", "velocity")
