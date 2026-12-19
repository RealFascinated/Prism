plugins {
	`java-library`
	`maven-publish`
	id("org.openapi.generator") version "7.28.0"
}

group = "cc.fascinated.prism"
version = "0.4.0"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
	withSourcesJar()
	withJavadocJar()
}

repositories {
	mavenCentral()
}

val jacksonVersion = "2.21.0"

dependencies {
	api("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")
	api("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:$jacksonVersion")
	api("org.openapitools:jackson-databind-nullable:0.2.6")
	api("jakarta.annotation:jakarta.annotation-api:3.0.0")
	testImplementation(platform("org.junit:junit-bom:5.13.4"))
	testImplementation("org.junit.jupiter:junit-jupiter")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val generatedDirectory = layout.buildDirectory.dir("generated/openapi")
val ingestSpec = layout.buildDirectory.file("ingest-openapi.json")

/**
 * Derives a spec holding only the ingest operation, the models it uses and the bearer security scheme,
 * so the generator never sees the rest of the backend API.
 */
val filterIngestSpec by tasks.registering {
	val fullSpec = file("../../backend/openapi.json")
	inputs.file(fullSpec)
	outputs.file(ingestSpec)
	doLast {
		@Suppress("UNCHECKED_CAST")
		val spec = groovy.json.JsonSlurper().parse(fullSpec) as Map<String, Any?>
		@Suppress("UNCHECKED_CAST")
		val paths = spec["paths"] as Map<String, Any?>
		@Suppress("UNCHECKED_CAST")
		val components = spec["components"] as Map<String, Any?>
		@Suppress("UNCHECKED_CAST")
		val schemas = components["schemas"] as Map<String, Any?>
		val keptSchemas = listOf("IngestRequest", "IngestEvent", "IngestMetric", "IngestHistogram", "IngestResponse", "RejectedEvent", "RejectedMetric")
		val filtered = mapOf(
			"openapi" to spec["openapi"],
			"info" to spec["info"],
			"paths" to mapOf("/v1/ingest" to paths["/api/v1/ingest"]),
			"components" to mapOf(
				"schemas" to schemas.filterKeys { it in keptSchemas },
				"securitySchemes" to components["securitySchemes"],
			),
		)
		ingestSpec.get().asFile.writeText(groovy.json.JsonOutput.toJson(filtered))
	}
}

/**
 * Generates the ingest client from the filtered spec. `apis` and `models` further limit what the
 * generator writes to the ingest API and its models.
 */
tasks.openApiGenerate {
	dependsOn(filterIngestSpec)
}

openApiGenerate {
	generatorName.set("java")
	library.set("native")
	inputSpec.set(ingestSpec.get().asFile.absolutePath)
	outputDir.set(generatedDirectory.get().asFile.absolutePath)
	apiPackage.set("cc.fascinated.prism.client.generated.api")
	modelPackage.set("cc.fascinated.prism.client.generated.model")
	invokerPackage.set("cc.fascinated.prism.client.generated")
	globalProperties.set(mapOf(
		"apis" to "IngestController",
		"models" to "IngestRequest,IngestEvent,IngestMetric,IngestHistogram,IngestResponse,RejectedEvent,RejectedMetric",
		"supportingFiles" to "",
		"apiDocs" to "false",
		"modelDocs" to "false",
		"apiTests" to "false",
		"modelTests" to "false",
	))
	configOptions.set(mapOf(
		"useJakartaEe" to "true",
		"openApiNullable" to "true",
		"dateLibrary" to "java8",
		"hideGenerationTimestamp" to "true",
	))
}

sourceSets {
	main {
		java {
			srcDir(files(generatedDirectory.map { it.dir("src/main/java") }).builtBy(tasks.openApiGenerate))
		}
	}
}

tasks.compileJava {
	dependsOn(tasks.openApiGenerate)
}

tasks.test {
	useJUnitPlatform()
}

publishing {
	publications {
		create<MavenPublication>("maven") {
			from(components["java"])
			pom {
				name = "Prism Java client"
				description = "Java client for sending events to a Prism server."
				url = "https://github.com/RealFascinated/Prism"
			}
		}
	}
	repositories {
		maven {
			name = "fascinated"
			url = uri("https://maven.fascinated.cc/releases")
			credentials {
				username = providers.gradleProperty("mavenUsername").orNull
				password = providers.gradleProperty("mavenPassword").orNull
			}
		}
	}
}
