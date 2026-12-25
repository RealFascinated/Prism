plugins {
	java
	id("org.springframework.boot") version "4.2.0"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "cc.fascinated.prism"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

repositories {
	mavenCentral()
}

dependencyManagement {
	imports {
		mavenBom("org.springframework.ai:spring-ai-bom:2.1.0")
	}
}

dependencies {
	implementation("org.springframework.ai:spring-ai-starter-mcp-server-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("io.micrometer:micrometer-registry-prometheus")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	compileOnly("org.projectlombok:lombok")
	annotationProcessor("org.projectlombok:lombok")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.flywaydb:flyway-database-postgresql")
	runtimeOnly("org.postgresql:postgresql:42.7.15")
	implementation("com.clickhouse:client-v2:0.11.3")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-session-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-data-redis")
	implementation("org.bouncycastle:bcprov-jdk18on:1.84")
	implementation("org.springframework.boot:spring-boot-starter-mail")
	implementation("com.github.kagkarlsson:db-scheduler-spring-boot-starter:17.3.0")
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
	implementation("com.github.bastiaanjansen:otp-java:2.2.0")
	implementation("com.networknt:json-schema-validator:3.0.8")
	implementation("software.amazon.awssdk:s3:2.60.2")
	implementation("com.twelvemonkeys.imageio:imageio-webp:3.15.3")
	implementation("net.coobird:thumbnailator:0.4.21")
	implementation("com.sksamuel.scrimage:scrimage-webp:4.3.2")
	implementation("com.maxmind.geoip2:geoip2:5.3.0")
	implementation("org.apache.commons:commons-compress:1.28.0")

	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter:2.0.5")
	testImplementation("org.testcontainers:testcontainers-postgresql:2.0.5")
	testImplementation("org.testcontainers:testcontainers-clickhouse:2.0.5")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val devStackUp = tasks.register<Exec>("devStackUp") {
	description = "Starts the dev compose stack and waits until it is healthy."
	group = "application"
	commandLine("docker", "compose", "-f", "../docker/compose.dev.yml", "up", "-d", "--wait")
}

tasks.bootRun {
	dependsOn(devStackUp)
	systemProperty("spring.profiles.active", System.getenv("SPRING_PROFILES_ACTIVE") ?: "dev")
}

tasks.withType<JavaCompile>().configureEach {
	options.compilerArgs.addAll(listOf("-Xlint:all,-processing", "-Werror"))
}

tasks.withType<Test> {
	useJUnitPlatform()
	// Each fork is its own JVM with its own Testcontainers set and Spring context cache, so forks never share state.
	maxParallelForks = 6
	// Forks are too short-lived for the optimizing compiler to pay off, and it competes with ClickHouse for the CPU.
	jvmArgs("-XX:TieredStopAtLevel=1")
}

tasks.test {
	// Tests read these outside the classpath. Undeclared, Gradle would replay a cached pass after they change.
	inputs.file("openapi.json").withPropertyName("committedOpenApiSpec").withPathSensitivity(PathSensitivity.RELATIVE)
	inputs.dir(file("../clients/test-vectors")).withPropertyName("clientTestVectors")
		.withPathSensitivity(PathSensitivity.RELATIVE)
	// Spring Boot binds these environment variables into the test context: the prefixes cover the properties
	// application.yml resolves and Spring's own relaxed binding, the exact names cover the rest.
	val environmentPrefixes = listOf(
		"PRISM_", "SPRING_", "SERVER_", "LOGGING_", "MANAGEMENT_", "SPRINGDOC_", "DB_SCHEDULER_", "CLICKHOUSE_",
		"CLIENT_IP_", "GEO_", "SMTP_", "S3_", "POSTGRES_", "DRAGONFLY_", "TOTP_", "MAIL_",
	)
	environmentPrefixes.forEach { prefix ->
		inputs.property("environment.prefix.$prefix", providers.environmentVariablesPrefixedBy(prefix))
	}
	listOf("PUBLIC_BASE_URL", "TZ", "LANG", "LC_ALL", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS").forEach { name ->
		inputs.property("environment.$name", providers.environmentVariable(name).orElse(""))
	}
}

// Regenerates the committed openapi.json from the running application (booted against Testcontainers).
tasks.register<Test>("exportOpenApi") {
	description = "Writes backend/openapi.json from the springdoc output."
	group = "documentation"
	testClassesDirs = sourceSets["test"].output.classesDirs
	classpath = sourceSets["test"].runtimeClasspath
	filter.includeTestsMatching("cc.fascinated.prism.OpenApiSpecTests")
	systemProperty("prism.openapi.export", "true")
	// Writes backend/openapi.json as a side effect and declares no outputs, so it must never be skipped or restored from cache.
	outputs.upToDateWhen { false }
	outputs.cacheIf { false }
}
