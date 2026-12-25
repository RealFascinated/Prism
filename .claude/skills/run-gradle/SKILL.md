---
name: run-gradle
description: Use when running any Gradle task in Prism (build, test, exportOpenApi), especially when several agents share the machine. Covers the lock script, background runs, log handling, and what never to do while builds may be running.
---

# Running Gradle in Prism

Several agents build at once, so every Gradle run goes through `scripts/gradle.sh`. It works from any directory, passes its arguments to `backend/gradlew` and returns gradlew's exit code. Send output to a log:

```
scripts/gradle.sh <tasks> > $TMPDIR/gradle-<topic>.log 2>&1
```

- It prints one line with the seconds spent waiting for the lock.
- Every run ends with the line `gradle.sh: exit <code>` on stderr, including duplicates, usage errors and INT/TERM/HUP. A run killed with SIGKILL cannot print it, so rely on the completion notice and give any loop a deadline.
- Targeted runs (`test` where every test task has a non-empty `--tests` filter, or compile-only tasks such as `compileJava`) overlap with each other, at most 3 across the machine. Everything else (`build`, a full `test`, `exportOpenApi`) runs alone. A run from your own checkout never overlaps with another run from the same checkout.
- If the same command from this checkout is already queued and not started, the script exits with code 75 and starts nothing: wait for the queued run instead of queuing it again. A command that has already started does not count, so re-run after changing files.
- Keep targeted flags simple (`--tests`, `--info`, `--rerun`); any other flag makes the run exclusive.
- Launch it with the Bash tool's `run_in_background` and wait for the completion notice.
- Never wait with `while pgrep -f ...; do sleep ...`: `pgrep -f` matches the waiting shell itself and the loop never ends. If you must poll, track the PID (`kill -0 $PID`) or the log file, with a deadline.
- Read only the log tail (`tail -n 80`) or `rg FAILED` it; never dump the whole log into context.
- Scripts that call gradlew directly (benchmarks) use `flock "${PRISM_GRADLE_LOCK:-$TMPDIR/gradle.lock}" <command>`, which excludes every other run.

## Tasks

- `scripts/gradle.sh build`: compile, test and check. Uses Testcontainers, so Docker must be running.
- `scripts/gradle.sh test --tests <pattern>`: targeted run while iterating.
- `scripts/gradle.sh exportOpenApi`: regenerates `backend/openapi.json`. Run it after changing endpoints or DTOs; the build fails if the file is stale.

Test results are cached across worktrees: `FROM-CACHE` or `UP-TO-DATE` on `:test` means the same code already passed and nothing ran. Add `--rerun` after `test` to force a real run, for example when chasing a flaky test or taking timings.

Iterate with targeted `--tests` runs, then run ONE full `build` at the end.

## Never while other builds may be running

- `git stash`, `git checkout` or any other repo-wide working-tree change in a checkout that is building: it swaps files under that build.
- `docker compose down -v` or resetting dev volumes.
