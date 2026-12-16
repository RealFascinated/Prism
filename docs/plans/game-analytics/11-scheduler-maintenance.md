# 11 · Coordinate builds, retention, reconciliation and deletion

## Purpose

Run the actor build on a schedule, shrink and extend retention safely, reconcile derived data and stop builds for deleted projects.

## Prerequisites

Merge [10](10-session-publication.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

New retention policy for metrics, full scans every cycle and individual actor deletion.

## Context

A/registry/task/RegistryTasks.java models a recurring db-scheduler task. P/service/ProjectCleanupService.java deletes ClickHouse rows before the project. Source mutations never retract materialized view output. Archived projects remain readable. db-scheduler's single-execution guarantee gives the per-kind exclusion, so the build keeps no lease columns of its own. The epoch and fence stay in actor_kinds as writer fences.

## Tasks

1. Create A/actor/task/ActorTasks.java and A/actor/service/ActorBuildService.java. Run every 30 s with one db-scheduler single-execution job per kind, scheduled fairly and bounded per run. One T and receipt horizon H are used by ActorReceiptScanner, SessionPublisher, FirstTouchMaintenance and VersionCleanup. Revisit late receipts, the advancing floor, due evidence and pending revisions even without new inserts. Within each kind's job it calls SessionPublisher (step 10). Publish lag and quality counts in the build diagnostics.

2. Create A/actor/service/ActorMaintenance.java. Extend P/service/{ProjectService,ProjectCleanupService}.java, I/service/IngestService.java and B/tenancy/org/service/OrgCleanupService.java. Fence project writes, bump the epoch, and drain in-flight internal and external producers and async buffers before any mutation. Reject stale writers. Persist the fence through failure and resume idempotently.

3. In A/clickhouse/ProjectEventMaintenance.java remove expired rows under the old floor before retention increases, and rewrite retention synchronously. Publish a new revision that rebuilds boundaries with surviving tails left-censored, so readers pinned to the old revision still see a consistent result. Reconcile actor_day by grouped raw extrema, bounded to the changed project and its month partitions, never a full scan. Reconcile actor_first_touch through its maintenance service. Exclude unknown history on extension. Verify all revisions and bindings are gone before the deletion cascade. Reopen only after verification.

4. Add T/analytics/actor/service/ActorMaintenanceTests.java and ActorBuildServiceTests.java for retries, concurrency, isolation and a three-project reconciliation that touches only the changed project. Check usage counters and separate metric maintenance remain untouched.

## Acceptance checks

Named tests (`ActorMaintenanceTests`, `ActorBuildServiceTests`) inject deletion during publish, retained-data shrink then extension, an old asynchronous insert and delayed TTL. They check equivalent project and org cleanup, archived reads, shutdown, eventual progress for a quiet kind and that reconciliation of the changed project leaves the other two projects' rows byte-identical.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'ActorTasks|ActorMaintenance|ActorBuildService' backend/src/main/java
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.actor.service.ActorMaintenanceTests' --tests 'cc.fascinated.prism.analytics.actor.service.ActorBuildServiceTests' > "$TMPDIR/gradle-11-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-11-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-11-build.log"
```

## Hand-off

Build coverage uses history_from, receipt_until H, built_at T, revision and quality counts. A fenced or unbuilt snapshot has no usable results.
