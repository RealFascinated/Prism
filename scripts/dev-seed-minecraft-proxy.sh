#!/usr/bin/env bash
# Seeds a second dev project, "Minecraft Proxy Network": a Velocity-style proxy registration with two Paper backends
# linked to it (lobby and survival), one backend name the proxy routes to that no server registers (creative), twenty-four
# synthetic players over eight days with network.join/heartbeat/switch/quit on the proxy, backend player.* events for
# the registered backends, returning players for Retention, and gauges for the backends and the proxy.
# Everything goes through the real API, like dev-seed-minecraft.sh, and runs once per project: the script stops when
# the project slug already exists. Re-seed by archiving and deleting the project first.
# Usage: PRISM_DEV_EMAIL=... PRISM_DEV_PASSWORD=... scripts/dev-seed-minecraft-proxy.sh [api-base-url]
set -euo pipefail

API="${1:-http://localhost:8080}/api/v1"
EMAIL="${PRISM_DEV_EMAIL:?set PRISM_DEV_EMAIL to the account that owns the seeded org}"
PASSWORD="${PRISM_DEV_PASSWORD:?set PRISM_DEV_PASSWORD}"
ORG_NAME="Minecraft Dev"
ORG_SLUG="minecraft-dev"
PROJECT_NAME="Minecraft Proxy Network"
PROJECT_SLUG="minecraft-proxy-network"
COOKIES="$(mktemp)"
SEED_BATCHES="$(mktemp)"
trap 'rm -f "$COOKIES" "$SEED_BATCHES"' EXIT
# shellcheck source=scripts/dev-seed-common.sh
source "$(dirname "${BASH_SOURCE[0]}")/dev-seed-common.sh"

seed_login
echo "Creating org and minecraft proxy project"
ORG_ID=$(seed_org_id "$ORG_NAME" "$ORG_SLUG")
PROJECT_ID=$(seed_project_create "$ORG_ID" "$PROJECT_NAME" "$PROJECT_SLUG")
KEY=$(seed_project_key "$PROJECT_ID")

# The proxy is registered first: a backend can only link to a registered proxy of the same project.
mapfile -t SERVER_IDS < <(seed_server_ids 3)
PROXY_ID="${SERVER_IDS[0]}"
LOBBY_ID="${SERVER_IDS[1]}"
SURVIVAL_ID="${SERVER_IDS[2]}"

echo "Registering proxy velocity-1 and backends lobby-1 and survival-1 (linked as lobby and survival)"
seed_register_server "$KEY" "$PROXY_ID" "$(jq -n '{name:"velocity-1",software:"velocity",plugin_version:"dev-seed"}')"
seed_register_server "$KEY" "$LOBBY_ID" "$(jq -n --arg p "$PROXY_ID" '{name:"lobby-1",software:"paper",plugin_version:"dev-seed",game_version:"1.21.8",proxy:{id:$p,backend:"lobby"}}')"
seed_register_server "$KEY" "$SURVIVAL_ID" "$(jq -n --arg p "$PROXY_ID" '{name:"survival-1",software:"paper",plugin_version:"dev-seed",game_version:"1.21.8",proxy:{id:$p,backend:"survival"}}')"

# Each line of the generator output is one ingest batch (events or gauges).
echo "Generating and ingesting eight days of proxy sessions and gauges"
python3 - "$PROXY_ID" "$LOBBY_ID" "$SURVIVAL_ID" >"$SEED_BATCHES" <<'PY'
import datetime
import json
import random
import sys
import uuid

PROXY_ID, LOBBY_ID, SURVIVAL_ID = sys.argv[1:4]
# Backend names as the proxy routes to them. "creative" has no registered server, so its time shows as Unknown.
BACKEND_SERVERS = {"lobby": LOBBY_ID, "survival": SURVIVAL_ID}
UNREGISTERED_BACKEND = "creative"
PLAYER_NAMES = [
    "Nimbus", "QuartzFox", "rowan_b", "SableKnight", "TinkerTom", "UmbraWolf", "vesper", "WispMage",
    "XenonBolt", "YarrowLeaf", "ZephyrRun", "BriskSky", "CobaltCat", "DuneRider", "EmberFox", "FrostPaw",
    "GlimmerMoth", "HazelHare", "IndigoOwl", "JasperLynx", "KestrelFin", "LumenRay", "MossBear", "NovaQuill",
]
BEDROCK_PLAYER = "vesper"
# Day 0 is the first seeded day and day 7 the last, so a day-0 player can return on D7 for Retention.
LAST_DAY = 7
BATCH_SIZE = 500
GAUGE_INTERVAL = datetime.timedelta(minutes=15)
HEARTBEAT_INTERVAL = datetime.timedelta(minutes=5)
SESSION_LENGTH_MIN = datetime.timedelta(minutes=10)
SESSION_LENGTH_MAX = datetime.timedelta(minutes=90)
DEATH_CHANCE = 0.15
SWITCH_CHANCE = 0.35
CREATIVE_SWITCH_CHANCE = 0.15
KICK_CHANCE = 0.05

rng = random.Random(20260918)
now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
# Day 0 starts at UTC midnight so a cohort lands on one calendar day, the way Retention groups players.
start = now.replace(hour=0, minute=0, second=0) - datetime.timedelta(days=LAST_DAY)


def iso(moment):
    return moment.strftime("%Y-%m-%dT%H:%M:%SZ")


def millis(moment):
    return int(moment.timestamp() * 1000)


def player_uuid(name):
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"prism-dev-minecraft-proxy:{name}"))


def random_between(low, high):
    return low + rng.random() * (high - low)


def active_days(first_day):
    # Returns on D1, D3 and D7 after the first day, so Retention has data for every window.
    days = {first_day}
    for offset in (1, 3, 7):
        if first_day + offset <= LAST_DAY and rng.random() < 0.7:
            days.add(first_day + offset)
    for day in range(first_day + 1, LAST_DAY + 1):
        if rng.random() < 0.15:
            days.add(day)
    return sorted(days)


def segments_for(session_start, session_end):
    # One session on the proxy is one or two backend segments: a switch in the middle, sometimes to the unregistered backend.
    first = "lobby" if rng.random() < 0.7 else "survival"
    if rng.random() >= SWITCH_CHANCE:
        return [(first, session_start, session_end)]
    switch_at = session_start + (session_end - session_start) * random_between(0.3, 0.7)
    if rng.random() < CREATIVE_SWITCH_CHANCE:
        second = UNREGISTERED_BACKEND
    else:
        second = "survival" if first == "lobby" else "lobby"
    return [(first, session_start, switch_at), (second, switch_at, session_end)]


sessions = []
for index, name in enumerate(PLAYER_NAMES):
    first_day = 0 if index < 22 else 1
    for day in active_days(first_day):
        day_start = start + datetime.timedelta(days=day)
        for _ in range(rng.randint(1, 2)):
            session_start = day_start + datetime.timedelta(seconds=rng.randint(0, 23 * 3600))
            length = datetime.timedelta(seconds=random_between(SESSION_LENGTH_MIN.total_seconds(), SESSION_LENGTH_MAX.total_seconds()))
            session_end = min(session_start + length, now - datetime.timedelta(minutes=2))
            if session_end <= session_start or session_start >= now:
                continue
            sessions.append({
                "name": name,
                "start": session_start,
                "end": session_end,
                "segments": segments_for(session_start, session_end),
                "join_host": "beta.example.net" if index % 5 == 4 else "play.example.net",
                "platform": "bedrock" if name == BEDROCK_PLAYER else "java",
                "reason": "kicked" if rng.random() < KICK_CHANCE else "disconnected",
            })
sessions.sort(key=lambda session: session["start"])

network_events = []
backend_events = []
for session in sessions:
    name = session["name"]
    actor = {"actor_kind": "player", "actor_id": player_uuid(name)}
    first_backend = session["segments"][0][0]
    network_events.append({**actor, "event_name": "network.join", "timestamp": iso(session["start"]), "properties": {
        "layer": "proxy", "server": PROXY_ID, "player_uuid": actor["actor_id"], "player_name": name, "to_server": first_backend,
        "join_host": session["join_host"], "platform": session["platform"],
    }})
    for backend, segment_start, segment_end in session["segments"]:
        server_id = BACKEND_SERVERS.get(backend)
        if server_id is None:
            continue
        backend_base = {"layer": "backend", "player_uuid": actor["actor_id"], "player_name": name, "server": server_id}
        backend_events.append({**actor, "event_name": "player.join", "timestamp": iso(segment_start),
                               "properties": {**backend_base, "damage_type": rng.choice(["minecraft:mob_attack", "minecraft:fall", "minecraft:player_attack"])}})
        beat = segment_start + HEARTBEAT_INTERVAL
        while beat < segment_end:
            backend_events.append({**actor, "event_name": "player.heartbeat", "timestamp": iso(beat),
                                   "properties": {**backend_base, "active_ms": 300000, "window_ms": 300000}})
            beat += HEARTBEAT_INTERVAL
        if rng.random() < DEATH_CHANCE:
            death_moment = segment_start + (segment_end - segment_start) * rng.random()
            backend_events.append({**actor, "event_name": "player.death", "timestamp": iso(death_moment),
                                   "properties": {**backend_base, "damage_type": rng.choice(["minecraft:mob_attack", "minecraft:fall", "minecraft:player_attack"])}})
        leave_reason = "switched" if segment_end < session["end"] else "disconnect"
        backend_events.append({**actor, "event_name": "player.quit", "timestamp": iso(segment_end),
                               "properties": {**backend_base, "reason": leave_reason,
                                              "active_ms": 150000, "window_ms": 300000}})
    # Proxy switches and heartbeats mirror the segments; the proxy heartbeat reports the player the proxy can see.
    for (previous_backend, _, switch_at), (next_backend, _, _) in zip(session["segments"], session["segments"][1:]):
        network_events.append({**actor, "event_name": "network.switch", "timestamp": iso(switch_at), "properties": {
            "layer": "proxy", "server": PROXY_ID, "player_uuid": actor["actor_id"], "player_name": name, "from_server": previous_backend, "to_server": next_backend}})
    beat = session["start"] + HEARTBEAT_INTERVAL
    while beat < session["end"]:
        network_events.append({**actor, "event_name": "network.heartbeat", "timestamp": iso(beat),
                               "properties": {"layer": "proxy", "server": PROXY_ID, "player_uuid": actor["actor_id"], "player_name": name}})
        beat += HEARTBEAT_INTERVAL
    last_backend = session["segments"][-1][0]
    network_events.append({**actor, "event_name": "network.quit", "timestamp": iso(session["end"]), "properties": {
        "layer": "proxy", "server": PROXY_ID, "player_uuid": actor["actor_id"], "player_name": name, "from_server": last_backend, "reason": session["reason"]}})

events = sorted(network_events + backend_events, key=lambda event: event["timestamp"])


def online_on_backend(server_id, moment):
    count = 0
    for session in sessions:
        for backend, segment_start, segment_end in session["segments"]:
            if BACKEND_SERVERS.get(backend) == server_id and segment_start <= moment < segment_end:
                count += 1
    return count


def online_on_proxy(moment):
    return sum(1 for session in sessions if session["start"] <= moment < session["end"])


metrics = []
moment = start
while moment <= now:
    window_start = moment - GAUGE_INTERVAL
    metrics.append({"name": "minecraft.proxy_online", "kind": "gauge", "labels": {"server": PROXY_ID},
                    "start": millis(window_start), "end": millis(moment), "value": float(online_on_proxy(moment))})
    for server_id in (LOBBY_ID, SURVIVAL_ID):
        gauges = {
            "minecraft.online": float(online_on_backend(server_id, moment)),
            "minecraft.tps": round(min(20.0, random_between(18.5, 20.0)), 2),
            "minecraft.mspt": round(random_between(14.0, 32.0), 2),
            "minecraft.heap_used_bytes": float(int(random_between(1.2e9, 3.1e9))),
            "minecraft.loaded_chunks": float(int(random_between(900, 1400))),
        }
        for gauge_name, value in gauges.items():
            metrics.append({"name": gauge_name, "kind": "gauge", "labels": {"server": server_id},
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
print(f"{len(sessions)} proxy sessions, {len(events)} events, {len(metrics)} gauge points", file=sys.stderr)
PY

seed_ingest "$KEY" "$SEED_BATCHES"

cat <<EOF
Seeded minecraft project "$PROJECT_NAME" (slug $PROJECT_SLUG) in org "$ORG_NAME" (slug $ORG_SLUG).
Project id: $PROJECT_ID
Proxy: velocity-1 ($PROXY_ID). Backends: lobby-1 ($LOBBY_ID, linked as lobby), survival-1 ($SURVIVAL_ID, linked as survival).
Unlinked backend name: creative (no server registered).
EOF
