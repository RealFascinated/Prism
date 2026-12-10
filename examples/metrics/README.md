# Metrics example

Records a counter, a gauge and a histogram with the Prism client. The client aggregates them and
sends one point per series every few seconds.

```sh
bun install
PRISM_URL=https://prism.example.com/api PRISM_API_KEY=<api key> bun run start
```

The same with the Java client:

```java
try (PrismClient prismClient = PrismClient.builder()
	.baseUrl("https://prism.example.com/api")
	.apiKey("api key")
	.metricsFlushInterval(Duration.ofSeconds(5))
	.build()) {
	Counter requests = prismClient.counter("http.requests", Map.of("route", "/users"));
	Gauge queueDepth = prismClient.gauge("queue.depth");
	Histogram latency = prismClient.histogram("http.latency_ms", Map.of("route", "/users"));

	for (int i = 0; i < 100; i++) {
		requests.add();
		queueDepth.set(i % 50);
		try (Histogram.Timer timer = latency.startTimer()) {
			Thread.sleep(5 + (long) (Math.random() * 45));
		}
	}
}
```
