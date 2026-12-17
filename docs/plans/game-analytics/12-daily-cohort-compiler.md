# 12 · Compile daily actor facts and cohorts

## Purpose

Compile exact activity, joins and observation windows. Compute exact-day return and bounded inactivity churn.

## Prerequisites

Merge [11](11-scheduler-maintenance.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Public API changes, session math, acquisition, first-ever claims and sampling.

Rolling return, predictions, value attribution, external API changes and approximate sketches.

## Context

actor_day holds project, actor_kind, day, event_name, actor_id and first_at/last_at extrema. A/actor/service/ActorSnapshotService.snapshot supplies rules and H. Default query span is 400d, project retention may reach 1825d.

Q/compiler/ActorDailySql.java provides exact qualified membership by typed actor and UTC day. H is the receipt watermark. Ingest allows 7 days of lateness. Unbuilt history and incomplete horizons must be distinguishable from zero.

## Tasks

1. Create Q/compiler/{ActorQueryCompiler,ActorPlan,ActorWindow,ActorDailySql}.java. Use internal immutable plans until public exposure. Keep shape validation pure. At execution bind project, enabled kind, nonempty ID, qualifying event names, max(history_from,retained floor), time upper bound and H. Bound all scans including lookbacks by Q/config/QueryProperties.java. Fail invalid_query over budget. Define a separate authorized retained-history scan budget in QueryProperties for first-observation lookbacks up to 1825 days. Keep user display windows bounded at 400 days. Reject excess work without truncating a lifetime count.

2. Choose the source by required precision. Use grouped actor_day for complete UTC days and raw events for disjoint partial ranges, sub-day precision, multiplicity and partition property filtering. Apply partition equality to every lookback. Drop the partial oldest day for daily cohorts. Never use events_hourly. Preserve observed first/last epoch ms for actors active in range through range end.

3. Implement dau, wau, mau as exact rolling unique membership on 1/7/30 inclusive dates, stickiness = DAU/MAU. Classify new_actors and returning_actors from the first observed retained qualifying day. Qualifying event names, streams and the firstActivity event come only from the project type's declared activity rules (`R/projecttypes/<type>/pack.json`); the compiler names no game event. Qualifying events count even if idle. Count the first firstActivity event per typed actor and scope once as new_entries, and every later firstActivity event as returning_entries even on that day. Exclude traits. Select the stream explicitly. The Minecraft pack declares network.join and network.heartbeat for network reach and player.join and player.heartbeat for backend reach. Use unique typed IDs across names.

4. Add T/analytics/query/compiler/ActorDailySqlTests.java comparing results against clients/test-vectors/actors.json before and after merges. Keep unavailable windows null, observed zero separate and recent coverage provisional.

5. Add Q/compiler/ActorCohortSql.java to Q/compiler/ActorQueryCompiler.java. Accept 1–365 integer horizon_days for cohort_size, retained_actors, retention and churn. Require compatible metrics sharing a horizon. Anchor daily cohorts at the minimum retained qualifying day across all history. Apply partition selection before membership and minimum.

   Cost caps (provisional until step 32 signs off): a cohort-family request's join probes (cohort days × horizon values) may not exceed 2,700, for example 90 days × 30 horizons. Larger requests return invalid_query before any scan. Every cohort-family result, including the step 34 matrix, uses this probe budget. Set the caps in QueryProperties; step 32 records the measured p95 latency at the cap.

   actor_day reads return building until the project's backfill progress (05) is complete for every retained month.

6. For day d join exact membership on d+N to the original cohort. Return denominator, numerator and fraction in [0,1]. Churn uses all distinct actives on d absent on every date d+1 through d+N, divided by that baseline. Reappearance later does not change it.

7. Add Q/compiler/ActorCoverage.java to derive settled_through and provisional_from from H, lateness, history gaps and window bounds. Null immature outcomes, missing history and zero-denominator ratios. Reject requests exceeding internal work limits. Add T/analytics/query/compiler/ActorCohortSqlTests.java. Use the ingest past-skew bound of seven days as the lateness allowance. For D7 the entire UTC day d+7 and seven additional days must have elapsed at H.

## Acceptance checks

Check 30 distinct dates for one ID give MAU one, same-day rejoin, duplicate event names, first_seen before chart start, partial today, future suppression, partitioned lookback, over-budget and scope isolation.

Verify one of two at D7 gives 0.5, D6 or D8 alone gives no D7 credit, return on D6 prevents seven-day churn, incomplete D7 stays null through allowed lateness. Include expired history and two projects.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'ActorDailySql|ActorQueryCompiler' backend/src/main/java
rg -n 'ActorCohortSql|settledThrough' backend/src/main/java
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-12-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-12-build.log"
```

## Hand-off

ActorPlan carries validated kind, family, metrics, grouping, filters, UTC window and published snapshot. ActorDailySql supplies exact scoped membership.

ActorCohortSql accepts a scoped entrant relation and keeps each entrant’s baseline dimensions through the return join.
