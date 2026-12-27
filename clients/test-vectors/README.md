# Test vectors

`histogram-v1.json` pins the histogram bucket scheme and the metric flush payloads. Both the
TypeScript (`clients/typescript/test/metrics.test.ts`) and the Java
(`clients/java/src/test/java/.../MetricRegistryTest.java`) tests load it, so the two clients stay
identical. Change it only together with a new version of the scheme.

## actors.json

`actors.json` pins the actor analytics rules (daily membership, cohort returns, sessions, wire windows and network topology). Every expected value is derived by hand from `docs/plans/game-analytics`. The TypeScript oracle `benchmarks/games/minecraft/actors.test.ts` recomputes each value by enumeration and compares it with the file, so a wrong expectation fails there before any compiler or builder is involved.

Units and conventions:

- Times are UTC epoch milliseconds. Ranges are half-open `[start, end)`.
- Dates are `YYYY-MM-DD` in UTC. A day number is `floor(ms / 86400000)`.
- `projects` maps names to fixed UUIDs. Every case names its project. An event may name another project to show that it is excluded.
- `kind` is `web` or `player`. Actor IDs are opaque strings and may repeat across kinds.
- `received` is the receipt clock in milliseconds. Ingest accepts an event when `received - maxTimestampAgeMs <= at <= received + maxTimestampFutureMs`. An empty actor ID is rejected first.
- Session `reason` is `quit`, `next_join` (a repeated join closed it), `idle` (a join or the watermark after at least 150 s without events, closed at the last event seen; a quit always closes as `quit` at its own time, and a heartbeat after silence continues the session), `gap` (a web visit followed by a 1800 s gap), or `null` (still open at the watermark).
- A lifecycle session is one connection that may hold several connected ranges. A quit and the next join on the same partition merge when the gap is at most the grace (60 s by default). On a proxy stream, a connection another proxy's join took over stays live until it quits or is silent for 150 s; its next heartbeat or switch after that proxy quits continues the session from the quit. `connectedMs` sums the ranges and `spanMs` is `endAt - startAt`.
- `activeRanges` come from the `player.heartbeat` and `player.quit` properties `window_ms` and `active_ms`: each report covers `[at - window_ms, at - window_ms + active_ms)`, clipped to the connected ranges.
- A web visit has no connected or active time, only `spanMs`.
- Topology rows: a network session is one connection (`source` proxy or backend). A server visit is one connected range on one server, so a quit and reconnect within grace makes two visits. A proxy visit is dropped where a backend visit of the same actor on the same server overlaps it.
- Wire outcomes use the lowercase `RejectionCode` names. `partialErrors` counts indexed event rejections. `overflowedMetrics` is the response's metric overflow count and is kept separate.

The file is the reference only. Benchmark fixtures for these rules come from `benchmarks/games/minecraft/actors.ts`, which produces traffic but no expectations.
