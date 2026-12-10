---
name: run-gradle
description: Use when running any Gradle task in Prism (build, test, exportOpenApi), especially when several agents share the checkout. Covers the shared lock, background runs, log handling, and what never to do while builds may be running.
---

# Running Gradle in Prism

Several agents share one checkout, so builds must queue and must not be waited on with fragile loops.

## Command

Always run from `backend/` in the repo root, behind the shared lock, with output sent to a log:

```
flock $TMPDIR/gradle.lock ./gradlew <tasks> > $TMPDIR/gradle-<topic>.log 2>&1
```

- Builds queue behind other builds on the lock, so a slow-looking build may just be waiting its turn.
- Launch it with the Bash tool's `run_in_background` and wait for the completion notice.
- Never wait with `while pgrep -f ...; do sleep ...`: `pgrep -f` matches the waiting shell itself and the loop never ends. If you must poll, track the PID (`kill -0 $PID`) or the log file, with a deadline.
- Read only the log tail (`tail -n 80`) or `rg FAILED` it; never dump the whole log into context.

## Tasks

- `./gradlew build`: compile, test and check. Uses Testcontainers, so Docker must be running.
- `./gradlew test --tests <pattern>`: targeted run while iterating.
- `./gradlew exportOpenApi`: regenerates `backend/openapi.json`. Run it after changing endpoints or DTOs; the build fails if the file is stale.

Iterate with targeted `--tests` runs, then run ONE full `./gradlew build` at the end.

## Never while other builds may be running

- `git stash`, `git checkout` or any other repo-wide working-tree change: it swaps files under someone else's build.
- `docker compose down -v` or resetting dev volumes.
