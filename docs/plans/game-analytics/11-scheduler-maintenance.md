# 11 · Coordinate builds, retention, reconciliation and deletion

> Superseded on 2026-12-28: builds are scheduled and events are maintained by the actor engine described in [actor-engine.md](../../actor-engine.md). The text below is the original plan.

## Purpose

Run the actor build on a schedule, shrink and extend retention safely, reconcile derived data and stop builds for deleted projects.

## Prerequisites

Merge [09](09-first-touch.md) and [10](10-session-publication.md) first. Step 09's remaining tasks (first-touch binding install, fence and repair) are tasks 5 and 6 here.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

New retention policy for metrics, full scans every cycle and individual actor deletion.

## Context

A/registry/task/RegistryTasks.java models a recurring db-scheduler task. P/service/ProjectCleanupService.java deletes ClickHouse rows before the project. Source mutations never retract materialized view output. Archived projects remain readable. db-scheduler's single-execution guarantee gives the per-kind exclusion, so the build keeps no lease columns of its own. The epoch and fence stay in actor_kinds as writer fences.

## Tasks

1. Create A/actor/task/ActorTasks.java and A/actor/service/ActorBuildService.java. Run every 30 s with one db-scheduler single-execution job per kind, scheduled fairly and bounded per run. One T and receipt horizon H are used by ActorReceiptScanner, SessionPublisher, FirstTouchMaintenance and VersionCleanup. Revisit late receipts, the advancing floor, due evidence and pending revisions even without new inserts. Within each kind's job it calls SessionPublisher (step 10). Publish lag and quality counts in the build diagnostics.

2. Create A/actor/service/ActorMaintenance.java. Extend P/service/{ProjectService,ProjectCleanupService}.java, I/service/IngestService.java and B/tenancy/org/service/OrgCleanupService.java. Fence project writes, bump the epoch, and drain in-flight internal and external producers and async buffers before any mutation. Reject stale writers: ingest keeps the single fenced check and captures no epoch, so maintenance and the publisher compare the epoch instead. Persist the fence through failure and resume idempotently.

3. In A/clickhouse/ProjectEventMaintenance.java remove expired rows under the old floor before retention increases, and rewrite retention synchronously. Publish a new revision that rebuilds boundaries with surviving tails left-censored, so readers pinned to the old revision still see a consistent result. Reconcile actor_day by grouped raw extrema, bounded to the changed project and its month partitions, never a full scan. Reconcile actor_first_touch through its maintenance service. Exclude unknown history on extension. Verify all revisions and bindings are gone before the deletion cascade. Reopen only after verification.

4. Add T/analytics/actor/service/ActorMaintenanceTests.java, ActorBuildServiceTests.java and FirstTouchMaintenanceTests.java for retries, concurrency, isolation and a three-project reconciliation that touches only the changed project. Check usage counters and separate metric maintenance remain untouched.

5. Create A/actor/service/FirstTouchMaintenance.java (moved from step 09). Fence writes and drain async inserts during initial binding installation and activation. Install bindings (`actor_touch_bindings`, V56, from the validated pack declarations) before backfilling retained events with the identical grouped SELECT per project/kind/revision under the fence. Make repeated inserts merge-safe. For rule changes install the next revision, backfill, reconcile, publish revision by CAS then retire obsolete bindings/states after readers finish. Gate ingest until bootstrap completes. The web `page_view` binding waits on the open question in step 09.

6. Extend A/clickhouse/ProjectEventMaintenance.java for both relations (moved from step 09). Include orphan revisions. On advancing history floor remove expired winners and reseed affected keys from retained input under exclusion before marking coverage complete. Reconcile TTL-deleted winners using retained activity membership including missing keys. Shrink first, preserve gaps on extension. Never show an expired first touch during repair. A binding with no entry is different from a missing state for an observed entry. Publish coverage with the same epoch as session progress.

## Acceptance checks

Named tests (`ActorMaintenanceTests`, `ActorBuildServiceTests`) inject deletion during publish, retained-data shrink then extension, an old asynchronous insert and delayed TTL. They check equivalent project and org cleanup, archived reads, shutdown, eventual progress for a quiet kind and that reconciliation of the changed project leaves the other two projects' rows byte-identical.

First-touch repair (`FirstTouchMaintenanceTests`) checks first missing then known, late earlier activity, tied receipts, another kind or project, expired winner, retry before and after merge, staged rules, deletion, and loading a third dimension without altering any table.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'ActorTasks|ActorMaintenance|ActorBuildService|FirstTouchMaintenance' backend/src/main/java
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.actor.service.ActorMaintenanceTests' --tests 'cc.fascinated.prism.analytics.actor.service.ActorBuildServiceTests' --tests 'cc.fascinated.prism.analytics.actor.service.FirstTouchMaintenanceTests' > "$TMPDIR/gradle-11-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-11-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-11-build.log"
```

## Hand-off

Build coverage uses history_from, receipt_until H, built_at T, revision and quality counts. A fenced or unbuilt snapshot has no usable results. FirstTouchMaintenance owns first-touch binding and repair writes; actor_first_touch is reconciled through it.
