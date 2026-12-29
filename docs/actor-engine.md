# Actor engine

How stored events become sessions, presence, retention and playtime. The code is `analytics/actor/{engine,document,tile}`, the ingest side is `analytics/ingest/commit` and the read side is `analytics/query/{compiler,service}/actor`.

The idea is that nothing about an actor is worked out when somebody asks. One loop follows the stored events, keeps one document per actor and place, and keeps the counts over all actors by adding what each change of a document changes. A page reads counts; only questions about single actors, or about combinations nothing counts, read documents.

## Ingest groups

Requests are collected into groups. A group takes the next number from Postgres and is stored in `ingest_groups` with its encoded rows before ClickHouse sees them. It leaves that table once ClickHouse holds the rows and the ledger of batches. A request is answered as soon as its rows are stored. A crash or an outage leaves the group in the table, and it is written again with the same rows and the same deduplication token, so nothing is lost or doubled. When too many groups stay behind, also because only the ledger or the log itself cannot be written, new requests are refused until some are finished. Every number below the oldest open group is final, which makes "everything up to group N" an exact set of events.

`events.ingest_group` carries the number. Events from before groups were counted have group 0.

## What is stored

| Where | Holds |
|---|---|
| `actor_history` (ClickHouse) | one row per actor and place, its **document**: the days it was seen, its sessions with their connected and active ranges, its entries and its first touches |
| `actor_recent` (ClickHouse) | documents that changed since `actor_history` was written, complete, one row per change |
| `actor_tiles` (Postgres) | counts over all actors of a place, one row per stretch of time, called **tiles** |
| `actor_live` (Postgres) | the active time of sessions that still run |
| `actor_kinds` (Postgres) | per kind: which of the above is current |

A place is the whole project, one partition (a server) or a name a proxy routes to. `TileFamily` lists what tiles count.

A **build** is one complete replay of a kind under one set of rules. A **generation** labels a set of documents. A **revision** is one commit, and documents, tiles and live sessions carry the revision that wrote them.

A session that still runs costs nothing while time passes: its document says that it is open, its range is counted only where it began, and a reader adds what it amounts to at the instant the answer is for. Heartbeats only change `actor_live` and the active time in the tiles.

## The commit point

The row in `actor_kinds` names the build, the generations, the revision and the last ingest group it contains. Documents are written to ClickHouse first and count only once that row names their revision. The row, the tiles and the live sessions are committed in one Postgres transaction. A query reads the row once and applies it to everything it reads, so its numbers always belong together.

An attempt that may have written documents without committing leaves its revision in `voided_revisions`, which readers skip. Every commit checks the lease, the epoch and the state it started from, so a second backend, or one that was away for a while, can never commit over another.

## One pass

One backend holds the lease (`actor_engine_lease`) and runs `ActorEngine.tick()` every five seconds (`prism.actor-build.tick-interval`).

1. Read the events of new groups, for all kinds in one statement, and give them to the `KindReducer` of each kind.
2. The reducer keeps every actor whose sessions can still change in memory (`LiveActor`), folded up to a checkpoint a little back, with the newer events held in order. An older event, or an actor that is not in memory, is loaded: its document, and its events since the last point nothing reaches across (`ReplayStart`). An event of any age is handled this way, so late data costs one actor and never more. When many actors come back at once they are replayed in parts whose events fit in memory (`ActorLoader`).
3. Close every changed actor at the watermark and compare its document with the one before. The difference goes into the tiles (`DocumentTiles`), and the document into `actor_recent` when its row changed.
4. Commit. Time alone also changes actors (a grace, idle or inactivity limit), so each actor knows its next deadline.

## Compaction

Changed documents pile up in `actor_recent`, and every query on documents looks through them. Once they are half as many or half as large as those in `actor_history`, or many revisions were voided, a job merges both into a new generation. The same job runs once a day for a kind with changes when its oldest day has expired, so a quiet kind does not keep replaced documents past the retention. New changes go to a new label from the moment it starts, so publishing continues. A document that did not change is copied; nothing is computed from events.

## Recovery

Nothing in memory is needed. A new leader reads the row, loads the actors whose sessions can still change and continues at the ingest cursor. The same happens to a kind after any failure.

## Rebuilds

A kind is replayed from its events into a new build when its rules change, when its retention changes, when events were deleted, and after an upgrade that asks for it. The old build stays readable until the new one is committed, except after a deletion: `ActorMaintenance` fences the project, and its readers wait for the new build.

A rebuild takes about `prism.actor-build.rebuild-memory` of the heap (512 MB) however large the project is, and one rebuild works at a time:

- It reads the events in slices of time that are cut by their number, also within an hour. A slice that still holds too many is read again in halves.
- It begins with all actors. When the replayed sessions outgrow their share, half of the actors are set aside and replayed later from the start (`ActorShard`). A project with twice the sessions is read about twice as often, so less memory costs time and never the rebuild.
- The counts go to a temporary file in sorted runs (`TileRuns`) and are added up and stored once at the end, a few megabytes at a time.

What is stored while a rebuild runs is caught up like any other backlog: `prism.actor-build.groups-per-read` ingest groups are read at a time, and what they changed is written once it fills its share of the memory. Late events hardly count towards that, because their actors are read back at the end of a step, however many of them there are.

The names proxies route to (`RoutedNames`) are fixed for a build. Counts of a server that was linked to another name since are answered from documents until the next rebuild.

## Cleanup

`EngineCleanup` deletes builds, generations and versions that no kind has named for longer than an answer can take. Each is judged on its own, so a kind that is fenced or keeps failing holds back nothing else, and neither does a partition that cannot be dropped.

## Reading

`ActorPlan.isCounted` and `RetentionMatrixSpec.isCounted` decide where a query goes.

- **Counts** (`ActorCountReader`): presence, concurrent players, session totals, active days, playtime per day, entries, cohort retention, churn, and first sessions, also by where players came from. The cost follows the number of tiles in the range and not the number of actors, sessions or events.
- **Documents** (`ActorRows`): rankings, reach, playtime buckets, gaps between sessions, rolling retention, anything with a segment or a property filter, and acquisition splits by stream. A row of `actor_recent` takes the place of the one in `actor_history`. Rows are in the order of `last_day`, so a query reads only the actors seen since its window began. An actor of a server known under several names has several rows, which are merged.
- **Events**: the ping statistics, and a player's page, which reads only the hours the player's document says it was seen in.

## Testing

`IncrementalAnswerTests` feeds random histories group by group, kills the engine at random commits and compares every answer, counted and from documents, with a full rebuild of the same events. Run it after any change here. `benchmarks/actors/` measures the engine and the pages.
