#!/usr/bin/env bash
# The isolated stack of the actor benchmark: compose project prism-actors with its own containers, volumes and ports,
# plus one backend jar on 127.0.0.1:48080. Never touches the dev or prism-bench stacks.
# usage: stack.sh up | wipe | start <jar> [backend args...] | stop | save <name> | restore <name>
set -euo pipefail

ACTORS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE_PROJECT="prism-actors"
WORK_DIR="${ACTORS_WORK_DIR:-${TMPDIR:-/tmp}/actorbench}"
PID_FILE="$WORK_DIR/backend.pid"
LOG_FILE="$WORK_DIR/backend.log"
API_URL="http://127.0.0.1:48080"
JVM_OPTS="${ACTORS_JVM_OPTS:--XX:+UseZGC -Xms2g -Xmx2g -XX:+AlwaysPreTouch -XX:+ExitOnOutOfMemoryError}"

mkdir -p "$WORK_DIR/snapshots"

actors_compose() {
	docker compose -p "$COMPOSE_PROJECT" -f "$ACTORS_DIR/compose.actors.yml" "$@"
}

backend_running() {
	[ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null
}

backend_start() {
	local jar="$1"
	shift
	if backend_running; then
		echo "backend already running (pid $(cat "$PID_FILE"))" >&2
		exit 1
	fi
	if curl -s -o /dev/null "$API_URL"; then
		echo "another backend already listens on $API_URL" >&2
		exit 1
	fi
	# shellcheck disable=SC2086
	setsid nohup java $JVM_OPTS -jar "$jar" --spring.profiles.active=bench \
		--server.port=48080 \
		--spring.datasource.url=jdbc:postgresql://127.0.0.1:45432/prism \
		--spring.data.redis.port=46379 \
		--spring.mail.port=41025 \
		--prism.public-base-url=http://localhost:48080 \
		--prism.clickhouse.url=http://127.0.0.1:48123 \
		--prism.storage.endpoint=http://127.0.0.1:49100 \
		--prism.storage.bucket=prism-actors \
		--prism.storage.access-key=prism-actors \
		--prism.storage.secret-key=prism-actors-secret \
		"$@" > "$LOG_FILE" 2>&1 < /dev/null &
	echo $! > "$PID_FILE"
	local deadline=$((SECONDS + 600))
	until curl -fsS "$API_URL/actuator/health" > /dev/null 2>&1; do
		if ! backend_running || [ "$SECONDS" -ge "$deadline" ]; then
			echo "backend did not become healthy, see $LOG_FILE" >&2
			exit 1
		fi
		sleep 1
	done
	echo "backend healthy (pid $(cat "$PID_FILE")) after ${SECONDS}s"
}

backend_stop() {
	if backend_running; then
		local backend_pid
		backend_pid="$(cat "$PID_FILE")"
		kill "$backend_pid"
		for _ in $(seq 1 60); do
			kill -0 "$backend_pid" 2>/dev/null || break
			sleep 1
		done
		kill -9 "$backend_pid" 2>/dev/null || true
	fi
	rm -f "$PID_FILE"
}

# Archives or replaces the Postgres and ClickHouse volumes of this project only, with the fixture state that matches them.
snapshot() {
	local action="$1" directory="$WORK_DIR/snapshots/$2" image script
	backend_stop
	actors_compose stop postgres clickhouse
	mkdir -p "$directory"
	if [ "$action" = save ]; then cp -p "$WORK_DIR/state.json" "$directory/"; else cp -p "$directory/state.json" "$WORK_DIR/"; fi
	for service in postgres clickhouse; do
		image="$(actors_compose config --images | grep "$([ $service = postgres ] && echo '^postgres:' || echo '^clickhouse/')")"
		if [ "$action" = save ]; then
			script="tar -C /data -cf /snapshot/$service.tar ."
		else
			script="find /data -mindepth 1 -delete && tar -C /data -xf /snapshot/$service.tar"
		fi
		docker run --rm --user 0:0 --entrypoint sh -v "${COMPOSE_PROJECT}_$service-data:/data" -v "$directory:/snapshot" "$image" -c "$script"
	done
	actors_compose up -d --wait
}

case "${1:-}" in
	up) actors_compose up -d --wait ;;
	wipe) backend_stop; actors_compose down -v ;;
	start) shift; backend_start "$@" ;;
	stop) backend_stop ;;
	save|restore) snapshot "$1" "$2" ;;
	*) echo "usage: stack.sh up | wipe | start <jar> [args...] | stop | save <name> | restore <name>" >&2; exit 2 ;;
esac
