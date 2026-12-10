#!/usr/bin/env bash
# Starts the isolated benchmark stack (compose project prism-bench) and the backend as a production-like jar.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"

mkdir -p "$BENCH_DIR"

bench_compose up -d --wait

if bench_backend_running; then
	echo "backend already running (pid $(cat "$BENCH_PID_FILE"))"
else
	flock "$BENCH_GRADLE_LOCK" bash -c "cd '$BENCH_REPO_DIR/backend' && ./gradlew bootJar --console=plain -q"
	cp "$BENCH_REPO_DIR/backend/build/libs/prism-backend-0.0.1-SNAPSHOT.jar" "$BENCH_JAR"
	# shellcheck disable=SC2086
	setsid nohup java $BENCH_JVM_OPTS -jar "$BENCH_JAR" --spring.profiles.active=bench \
		> "$BENCH_LOG_FILE" 2>&1 < /dev/null &
	echo $! > "$BENCH_PID_FILE"
fi

deadline=$((SECONDS + 180))
until curl -fsS "$BENCH_API_URL/actuator/health" > /dev/null 2>&1; do
	if ! bench_backend_running; then
		echo "backend exited, see $BENCH_LOG_FILE" >&2
		exit 1
	fi
	if [ "$SECONDS" -ge "$deadline" ]; then
		echo "backend not healthy after 180s, see $BENCH_LOG_FILE" >&2
		exit 1
	fi
	sleep 2
done
echo "bench stack up: backend $BENCH_API_URL (pid $(cat "$BENCH_PID_FILE")), logs in $BENCH_DIR"
