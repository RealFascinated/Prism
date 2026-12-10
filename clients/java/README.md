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

## Metrics

Counters, gauges and histograms are aggregated in memory and sent as one point per series every
metrics flush interval (default 10 seconds, `metricsFlushInterval` on the builder), and again on
`flush()` and `close()`. Windows with nothing to report send nothing. All instruments are thread safe.

```java
Counter requests = prismClient.counter("http.requests", Map.of("route", "/users"));
requests.add(); // or requests.add(5)

prismClient.gauge("queue.depth", Map.of("pool", "main")).set(42);

Histogram latency = prismClient.histogram("http.latency_ms", Map.of("route", "/users"));
latency.record(12.5);
try (Histogram.Timer timer = latency.startTimer()) { // records milliseconds when closed
	loadUser();
}
latency.time(() -> loadUser());
User user = latency.timeResult(() -> loadUser());
```

- `counter`, `gauge` and `histogram` (with or without labels) return the same instrument for the
  same name and labels, so they can be called on every request.
- A counter sends its increase since the last flush; a gauge sends its last value every window once
  it has been set; a histogram sends its observations in buckets (1.02 growth, at most 512 per
  point, values of zero or below are counted separately).
- Names use letters, digits, `_` and `.`, not starting with a digit, at most 128 characters. At most
  16 labels, keys up to 128 and values up to 256 characters. Invalid names, labels and values (a
  negative counter amount, `NaN`) are dropped and reported once to the error listener as
  `INVALID_METRIC`; nothing throws.
- At most `maxSeriesPerMetric` (default 1000) label sets per metric. Further ones are merged into
  the labels `{"__overflow__": "true"}` and the error listener gets `METRIC_SERIES_OVERFLOW` once per metric.
- Metric points use the same queue, batches, retries and `maxQueueSize` as events.

## Publishing

Releases are immutable, so the client is only published from a tag.

1. Bump `version` in `build.gradle.kts` and commit it.
2. Push the tag `java-client-v<version>` (for example `java-client-v0.2.0`). The tag must match `version` or the workflow fails.

The `Java client` workflow needs the repository secrets `MAVEN_USERNAME` and `MAVEN_PASSWORD`.
