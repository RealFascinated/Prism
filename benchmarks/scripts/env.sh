# Shared settings for the benchmark scripts. Sourced, never executed.
BENCH_SCRIPTS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BENCH_REPO_DIR="$(cd "$BENCH_SCRIPTS_DIR/../.." && pwd)"
BENCH_COMPOSE_FILE="$BENCH_REPO_DIR/docker/compose.bench.yml"
BENCH_COMPOSE_PROJECT="prism-bench"
BENCH_DIR="${BENCH_DIR:-/mnt/data/liam/claude/temp/bench}"
BENCH_PID_FILE="$BENCH_DIR/backend.pid"
BENCH_LOG_FILE="$BENCH_DIR/backend.log"
BENCH_JAR="$BENCH_DIR/prism.jar"
BENCH_API_URL="http://127.0.0.1:18080"
BENCH_GRADLE_LOCK="/mnt/data/liam/claude/temp/gradle.lock"

# Realistic production-like JVM flags: ZGC (generational only on JDK 25), fixed 4 GiB heap that is pre-touched so
# page faults never show up in a measurement, virtual threads come from application.yml (spring.threads.virtual).
BENCH_JVM_OPTS="${BENCH_JVM_OPTS:--XX:+UseZGC -Xms4g -Xmx4g -XX:+AlwaysPreTouch -XX:+ExitOnOutOfMemoryError -Xlog:gc*:file=$BENCH_DIR/gc.log:time,uptime:filecount=3,filesize=20m}"

# Every compose call goes through here so nothing can touch another project.
bench_compose() {
	docker compose -p "$BENCH_COMPOSE_PROJECT" -f "$BENCH_COMPOSE_FILE" "$@"
}

# Whether the pid file points at a live backend process.
bench_backend_running() {
	[ -f "$BENCH_PID_FILE" ] && kill -0 "$(cat "$BENCH_PID_FILE")" 2>/dev/null
}
