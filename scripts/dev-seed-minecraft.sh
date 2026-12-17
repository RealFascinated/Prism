#!/usr/bin/env bash
# Seeds a running dev instance with a Minecraft project: an org, a minecraft project, two proxy-less Paper servers,
# twelve synthetic players moving between them over three days (join, heartbeat, death, quit) and per-server gauges.
# Everything goes through the real API: login, org and project creation, a secret key, server registration and ingest.
# Usage: PRISM_DEV_EMAIL=... PRISM_DEV_PASSWORD=... scripts/dev-seed-minecraft.sh [api-base-url]
# The account must already exist (the instance is already set up). Run once per project: the script stops when the
# project slug already exists, because a second run would double count. Re-seed by archiving and deleting the project.
set -euo pipefail

API="${1:-http://localhost:8080}/api/v1"
EMAIL="${PRISM_DEV_EMAIL:?set PRISM_DEV_EMAIL to the account that owns the seeded org}"
PASSWORD="${PRISM_DEV_PASSWORD:?set PRISM_DEV_PASSWORD}"
ORG_NAME="Minecraft Dev"
ORG_SLUG="minecraft-dev"
PROJECT_NAME="Minecraft Network"
PROJECT_SLUG="minecraft-network"
COOKIES="$(mktemp)"
SEED_BATCHES="$(mktemp)"
INGEST_RESPONSE="$(mktemp)"
trap 'rm -f "$COOKIES" "$SEED_BATCHES" "$INGEST_RESPONSE"' EXIT

# call <method> <path> [json-body]: session-authenticated request with the XSRF header the API expects.
call() {
	local method="$1" path="$2" body="${3:-}"
	local xsrf
	xsrf=$(awk '$6 == "XSRF-TOKEN" { print $7 }' "$COOKIES" 2>/dev/null | tail -1)
	local args=(-sS --fail-with-body -X "$method" -b "$COOKIES" -c "$COOKIES" -H 'content-type: application/json' -H "X-XSRF-TOKEN: $xsrf" "$API$path")
	if [[ -n "$body" ]]; then
		args+=(-d "$body")
	fi
	curl "${args[@]}"
}

echo "Logging in as $EMAIL"
curl -sS -f -c "$COOKIES" "$API/setup/status" >/dev/null
call POST /auth/login "$(jq -n --arg e "$EMAIL" --arg p "$PASSWORD" '{email:$e,password:$p}')" >/dev/null

echo "Creating org and minecraft project"
ORG_ID=$(call GET /orgs | jq -r --arg s "$ORG_SLUG" '.[] | select(.slug == $s) | .id')
if [[ -z "$ORG_ID" ]]; then
	ORG_ID=$(call POST /orgs "$(jq -n --arg n "$ORG_NAME" --arg s "$ORG_SLUG" '{name:$n,slug:$s}')" | jq -r .id)
fi
EXISTING_PROJECT_ID=$(call GET "/orgs/$ORG_ID/projects" | jq -r --arg s "$PROJECT_SLUG" '.[] | select(.slug == $s) | .id')
if [[ -n "$EXISTING_PROJECT_ID" ]]; then
	echo "Project $PROJECT_SLUG already exists in $ORG_SLUG: the seed runs once per project and re-running would double count." >&2
	echo "To seed again, archive and delete project $EXISTING_PROJECT_ID, then re-run." >&2
	exit 1
fi
PROJECT_ID=$(call POST "/orgs/$ORG_ID/projects" "$(jq -n --arg n "$PROJECT_NAME" --arg s "$PROJECT_SLUG" '{name:$n,slug:$s,retentionDays:365,type:"minecraft"}')" | jq -r .id)

# Projects start with only the generic actor kind; the player kind comes from the minecraft preset.
call PUT "/projects/$PROJECT_ID/actor-kinds/player" '{"expectedRevision":0,"preset":"minecraft"}' >/dev/null
KEY=$(call POST "/projects/$PROJECT_ID/api-keys" '{"name":"Minecraft seed","kind":"SECRET"}' | jq -r .key)


# Server IDs must be UUIDv7; the generator prints the two IDs, one per line.
mapfile -t SERVER_IDS < <(python3 -c '
import secrets, time, uuid
for _ in range(2):
    unix_millis = time.time_ns() // 1_000_000
    random_a = secrets.randbits(12)
    random_b = secrets.randbits(62)
    value = (unix_millis << 80) | (0x7 << 76) | (random_a << 64) | (0b10 << 62) | random_b
    print(uuid.UUID(int=value))
    time.sleep(0.002)
')
LOBBY_ID="${SERVER_IDS[0]}"
SURVIVAL_ID="${SERVER_IDS[1]}"

echo "Registering servers lobby-1 and survival-1"
register_server() {
	local server_id="$1" name="$2"
	curl -sS --fail-with-body -X PUT "$API/servers/$server_id/registration" \
		-H "authorization: Bearer $KEY" -H 'content-type: application/json' \
		-d "$(jq -n --arg n "$name" '{name:$n,software:"paper",plugin_version:"dev-seed",game_version:"1.21.8"}')" >/dev/null
}
register_server "$LOBBY_ID" lobby-1
register_server "$SURVIVAL_ID" survival-1

# Each line of the generator output is one ingest batch (events or gauges); a batch is rejected only if the API says so.
echo "Generating and ingesting three days of sessions and gauges"
python3 - "$LOBBY_ID" "$SURVIVAL_ID" >"$SEED_BATCHES" <<'PY'
import datetime
import json
import random
import sys
import uuid

SERVER_IDS = sys.argv[1:3]
LOBBY_ID, SURVIVAL_ID = SERVER_IDS
PLAYER_NAMES = [
    "Ashfall", "BlockBard", "CreeperKiss", "DiamondDuke", "EnderPearl", "FlintWrap",
    "GoldenCarrot", "Hollowknight", "IronGolem", "JukeboxJoe", "KelpForest", "LavaLoop",
]
BATCH_SIZE = 500
GAUGE_INTERVAL = datetime.timedelta(minutes=15)
HEARTBEAT_INTERVAL = datetime.timedelta(minutes=10)
SESSION_LENGTH_MIN = datetime.timedelta(minutes=10)
SESSION_LENGTH_MAX = datetime.timedelta(minutes=90)
GAP_MIN = datetime.timedelta(minutes=30)
GAP_MAX = datetime.timedelta(hours=6)
DEATH_CHANCE = 0.15

rng = random.Random(20260917)
now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
start = now - datetime.timedelta(days=3)


def iso(moment):
    return moment.strftime("%Y-%m-%dT%H:%M:%SZ")


def millis(moment):
    return int(moment.timestamp() * 1000)


def player_uuid(name):
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"prism-dev-minecraft:{name}"))


def random_between(low, high):
    return low + rng.random() * (high - low)


# Sessions are built per player so a player never overlaps itself across the two servers.
sessions = []
for name in PLAYER_NAMES:
    cursor = start + datetime.timedelta(seconds=rng.randint(0, 3 * 3600))
    while cursor < now - SESSION_LENGTH_MIN:
        server_id = LOBBY_ID if rng.random() < 0.6 else SURVIVAL_ID
        length = datetime.timedelta(seconds=random_between(SESSION_LENGTH_MIN.total_seconds(), SESSION_LENGTH_MAX.total_seconds()))
        end = min(cursor + length, now - datetime.timedelta(minutes=2))
        sessions.append({"name": name, "server": server_id, "start": cursor, "end": end})
        cursor = end + datetime.timedelta(seconds=random_between(GAP_MIN.total_seconds(), GAP_MAX.total_seconds()))

events = []
for session in sessions:
    base = {"actor_kind": "player", "actor_id": player_uuid(session["name"])}
    properties = {"player_uuid": base["actor_id"], "player_name": session["name"], "layer": "backend",
                  "server": session["server"]}
    events.append({**base, "event_name": "player.join", "timestamp": iso(session["start"]), "properties": properties})
    beat = session["start"] + HEARTBEAT_INTERVAL
    while beat < session["end"]:
        events.append({**base, "event_name": "player.heartbeat", "timestamp": iso(beat),
                       "properties": {**properties, "active_ms": 300000, "window_ms": 300000}})
        beat += HEARTBEAT_INTERVAL
    if rng.random() < DEATH_CHANCE:
        death_moment = session["start"] + (session["end"] - session["start"]) * rng.random()
        events.append({**base, "event_name": "player.death", "timestamp": iso(death_moment), "properties": properties})
    events.append({**base, "event_name": "player.quit", "timestamp": iso(session["end"]),
                   "properties": {**properties, "reason": "disconnect", "active_ms": 150000, "window_ms": 300000}})
events.sort(key=lambda event: event["timestamp"])


def online_at(server_id, moment):
    return sum(1 for session in sessions if session["server"] == server_id and session["start"] <= moment < session["end"])


metrics = []
moment = start
while moment <= now:
    window_start = moment - GAUGE_INTERVAL
    for server_id in SERVER_IDS:
        labels = {"server": server_id}
        gauges = {
            "minecraft.online": float(online_at(server_id, moment)),
            "minecraft.tps": round(min(20.0, random_between(18.5, 20.0)), 2),
            "minecraft.mspt": round(random_between(14.0, 32.0), 2),
            "minecraft.heap_used_bytes": float(int(random_between(1.2e9, 3.1e9))),
            "minecraft.loaded_chunks": float(int(random_between(900, 1400))),
        }
        for gauge_name, value in gauges.items():
            metrics.append({"name": gauge_name, "kind": "gauge", "labels": labels,
                            "start": millis(window_start), "end": millis(moment), "value": value})
    moment += GAUGE_INTERVAL


def emit(key, items):
    for offset in range(0, len(items), BATCH_SIZE):
        batch = {
            "batch_id": str(uuid.uuid4()),
            "sent_at": iso(now),
            key: items[offset:offset + BATCH_SIZE],
        }
        print(json.dumps(batch, separators=(",", ":")))


emit("events", events)
emit("metrics", metrics)
print(f"{len(sessions)} sessions, {len(events)} events, {len(metrics)} gauge points", file=sys.stderr)
PY

batch_count=0
rejected_total=0
# post_batch <batch>: prints the ingest response. Enabling the player kind starts a backfill that pauses ingest for
# the project (503 project_maintenance), so that one answer is retried for up to five minutes.
post_batch() {
	local batch="$1" attempt status
	for attempt in $(seq 1 60); do
		status=$(printf '%s' "$batch" | curl -sS -o "$INGEST_RESPONSE" -w '%{http_code}' -X POST "$API/ingest" -H "authorization: Bearer $KEY" -H 'content-type: application/json' --data-binary @-)
		if [[ "$status" == "503" ]] && jq -e '.code == "project_maintenance"' "$INGEST_RESPONSE" >/dev/null; then
			sleep 5
			continue
		fi
		if [[ "$status" != 2* ]]; then
			echo "ingest failed after $batch_count batches: HTTP $status $(cat "$INGEST_RESPONSE")" >&2
			exit 1
		fi
		cat "$INGEST_RESPONSE"
		return 0
	done
	echo "project stayed under maintenance for five minutes" >&2
	exit 1
}

while IFS= read -r batch; do
	response=$(post_batch "$batch")
	rejected=$(jq '(.rejected // []) + (.rejected_metrics // []) | length' <<<"$response")
	if [[ "$rejected" != "0" ]]; then
		echo "  batch rejected items: $(jq -c '(.rejected // []) + (.rejected_metrics // [])' <<<"$response" | head -c 400)" >&2
		rejected_total=$((rejected_total + rejected))
	fi
	batch_count=$((batch_count + 1))
done <"$SEED_BATCHES"
echo "Ingested $batch_count batches, $rejected_total rejected items"

cat <<EOF
Seeded minecraft project "$PROJECT_NAME" (slug $PROJECT_SLUG) in org "$ORG_NAME" (slug $ORG_SLUG).
Project id: $PROJECT_ID
Servers: lobby-1 ($LOBBY_ID), survival-1 ($SURVIVAL_ID)
EOF
