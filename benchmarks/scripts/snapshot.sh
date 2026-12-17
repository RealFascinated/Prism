#!/usr/bin/env bash
# Saves or restores the prism-bench Postgres and ClickHouse named volumes as a snapshot, together with the seed file
# that matches them. Only the prism-bench volumes are touched; the dev stack is never addressed.
# usage: snapshot.sh save|restore <name>
#   save: stops the backend, Postgres and ClickHouse, archives both volumes, starts the stack again.
#   restore: stops the same, replaces both volumes with the archives, starts the stack again.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"

usage() {
	echo "usage: snapshot.sh save|restore <name>" >&2
	exit 2
}

[ $# -eq 2 ] || usage
action="$1"
name="$2"
case "$action" in
	save|restore) ;;
	*) usage ;;
esac
case "$name" in
	""|*[!A-Za-z0-9._-]*) echo "snapshot name may only contain letters, digits, '.', '_' and '-'" >&2; exit 2 ;;
esac

umask 077
snapshot_dir="$BENCH_SNAPSHOT_DIR/$name"
postgres_volume="${BENCH_COMPOSE_PROJECT}_postgres-data"
clickhouse_volume="${BENCH_COMPOSE_PROJECT}_clickhouse-data"
images="$(bench_compose config --images)"
postgres_image="$(grep '^postgres:' <<< "$images")"
clickhouse_image="$(grep '^clickhouse/' <<< "$images")"

for volume in "$postgres_volume" "$clickhouse_volume"; do
	if ! docker volume inspect "$volume" > /dev/null 2>&1; then
		echo "volume $volume does not exist; run scripts/up.sh first" >&2
		exit 1
	fi
done
if [ "$action" = restore ] && [ ! -f "$snapshot_dir/postgres.tar" ]; then
	echo "no snapshot named $name in $BENCH_SNAPSHOT_DIR" >&2
	exit 1
fi

# Runs a shell script in a throwaway container of the service's own image, so no extra image is pulled.
run_in_volume() {
	local image="$1" volume="$2" script="$3"
	docker run --rm --user 0:0 --entrypoint sh \
		-v "$volume:/data" -v "$snapshot_dir:/snapshot" "$image" -c "$script"
}

bench_stop_backend
bench_compose stop postgres clickhouse

if [ "$action" = save ]; then
	rm -rf "$snapshot_dir"
	mkdir -p "$snapshot_dir"
	run_in_volume "$postgres_image" "$postgres_volume" "tar -C /data -cf /snapshot/postgres.tar ."
	run_in_volume "$clickhouse_image" "$clickhouse_volume" "tar -C /data -cf /snapshot/clickhouse.tar ."
	cp -p "$BENCH_DIR/seed.json" "$snapshot_dir/seed.json"
	echo "saved snapshot $name to $snapshot_dir"
else
	run_in_volume "$postgres_image" "$postgres_volume" "find /data -mindepth 1 -delete && tar -C /data -xf /snapshot/postgres.tar"
	run_in_volume "$clickhouse_image" "$clickhouse_volume" "find /data -mindepth 1 -delete && tar -C /data -xf /snapshot/clickhouse.tar"
	cp -p "$snapshot_dir/seed.json" "$BENCH_DIR/seed.json"
	echo "restored snapshot $name"
fi

"$BENCH_SCRIPTS_DIR/up.sh"
