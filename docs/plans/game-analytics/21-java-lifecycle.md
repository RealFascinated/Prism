# 21 · Java client: actor lifecycle and collectors

## Purpose

Implement reusable lifecycle and idle-window measurement. Add bounded asynchronous Java collectors and labelled snapshots.

## Prerequisites

Merge [20](20-java-actors.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Server dependencies, synthetic visit keys, sender-side session stitching and hardware polling.

Paper world traversal, a second queue and player-level metric labels.

## Context

The typed queue captures event times before delivery. Backend heartbeat and quit carry integer window_ms and active_ms. Proxy evidence is presence only. Lifecycle policies are declared by preset.

J/MetricRegistry.java collects latched gauges repeatedly. A slow collector must publish one timestamped measurement per success. I/validation/MetricValidator.java reserves __overflow__ for the server.

## Tasks

1. Add J/lifecycle/{ActorLifecycle,LifecycleOptions,ActivitySource,ActivityWindow,IdleActivitySource}.java and J/PrismClient.java lifecycle(LifecycleOptions,ActivitySource). Options specify names, protected context, heartbeat, rejoin grace and presence-only mode. Provide boolean join(Actor,Map<String,Object>), heartbeat(Actor,long,long) and quit(Actor,String). Allow a transient client_ip on the network join without a second event.

2. Serialize per actor. Capture monotonic and wall clocks for automatic heartbeats and final quit. ActivitySource.drain(Actor,long nowNanos) returns List<ActivityWindow>. IdleActivitySource(Duration).markActive(Actor) counts the active prefix, closes a partial report on resume, splits at 300000 ms and removes state after quit. Require 0 ≤ active ≤ window. Never discard raw rapid reconnects.

3. Carry player_name and server on every player event. Freeze rejoin_grace_ms at backend join. Network mode emits network.join/heartbeat/quit with no invented active time. Provide snapshot-safe shutdown and preserve clocks across unchanged destination reloads. Add clients/java/src/test/java/cc/fascinated/prism/client/ActorLifecycleTest.java. Treat direct network.join as a one-off PrismClient.queueWithClientIp call, outside the proxy lifecycle.

4. Run mcp-sync (rules: MCP changes).

5. Update the SDK snippets (rules: client releases).

6. Add J/collector/{Collector,CollectorOptions,CollectorScheduler,CollectorStatus,MetricSink,HeapCollector}.java. Collector<T> exposes CompletionStage<T> collect() and void publish(T snapshot,MetricSink sink). register(name,collector,options) accepts enabled, interval, timeout and series cap. Return immutable statuses() with last success or sanitized failure.

7. Bound worker concurrency and in-flight work. Skip overlapping rounds, time out and discard retired results, isolate exceptions, cancel on close. Capture JVM heap off tick. Emit fresh gauges once into J/PrismClient.java with positive epoch-ms window ≤1h. Preserve existing counter/gauge/histogram APIs.

8. Add Builder.defaultLabels(Map<String,String>) with protected values. Update J/MetricRegistry.java and J/IngestLimits.java to count distinct emitted sets, reject reserved keys and report excess locally. Respect 16 labels, 128-character keys, 256-character values and 1000 active series per metric, 20000 per project. Report accepted server overflow separately.

9. Extend clients/java/src/test/java/cc/fascinated/prism/client/{MetricRegistryTest,MetricsClientTest}.java and add CollectorSchedulerTest.java beside them.

## Acceptance checks

Fake clocks cover idle threshold exactly 60 s, partial resume, long stall, out-of-order quit, 0 and 5 min grace, shutdown race, queue refusal and duplicate tasks. Verify no address on a heartbeat.

Verify no repeated stale gauges, latency isolation, timeout, close during collection, collision, server overflow and one mixed queue. No server classes may appear in the client.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-21-mcp.log" 2>&1)
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-21-client.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'ActorLifecycle|IdleActivitySource' clients/java/src
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'CollectorScheduler|defaultLabels' clients/java/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-21-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-21-build.log"
```

## Hand-off

ActorLifecycle and IdleActivitySource are server-independent. Adapters send observations and receive boolean queue results.

CollectorScheduler, MetricSink, HeapCollector and defaultLabels are the sole scheduler, sink, heap and label primitives for adapters.
