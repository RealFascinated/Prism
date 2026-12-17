pluginManagement {
	repositories {
		gradlePluginPortal()
		maven("https://repo.papermc.io/repository/maven-public/")
		maven("https://repo.opencollab.dev/main/")
	}
}

dependencyResolutionManagement {
	repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
	repositories {
		mavenCentral()
		maven("https://repo.papermc.io/repository/maven-public/")
		maven("https://repo.opencollab.dev/main/")
		maven("https://repo.viaversion.com") {
			content {
				includeGroup("com.viaversion")
			}
		}
		maven("https://jitpack.io") {
			content {
				includeGroupByRegex("com\\.github\\.NuVotifier.*")
			}
		}
	}
}

rootProject.name = "prism-minecraft"

includeBuild("../../clients/java")

include("common", "paper", "velocity", "bungeecord")
