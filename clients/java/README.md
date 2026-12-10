# Prism Java client

Java client for sending events to a Prism server. Points are queued and sent in the background.

## Install

Gradle:

```kotlin
repositories {
	maven("https://maven.fascinated.cc/releases")
}

dependencies {
	implementation("cc.fascinated.prism:prism-client:0.1.0")
}
```

Maven:

```xml
<repositories>
	<repository>
		<id>fascinated</id>
		<url>https://maven.fascinated.cc/releases</url>
	</repository>
</repositories>

<dependency>
	<groupId>cc.fascinated.prism</groupId>
	<artifactId>prism-client</artifactId>
	<version>0.1.0</version>
</dependency>
```

## Usage

```java
try (PrismClient prismClient = new PrismClient("https://prism.example.com/api", "api key")) {
	prismClient.queuePoint(new Point("name", 1.5, Map.of("property1", "value1")));
}
```

## Publishing

Releases are immutable, so the client is only published from a tag.

1. Bump `version` in `build.gradle.kts` and commit it.
2. Push the tag `java-client-v<version>` (for example `java-client-v0.2.0`). The tag must match `version` or the workflow fails.

The `Java client` workflow needs the repository secrets `MAVEN_USERNAME` and `MAVEN_PASSWORD`.
