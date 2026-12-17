#!/usr/bin/env bash
# Helpers shared by the dev Minecraft seed scripts. Sourced, never run on its own. The caller sets API, EMAIL,
# PASSWORD and COOKIES (a temp file) and enables `set -euo pipefail` before calling these.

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

# seed_login: signs the account in and keeps the session cookie in COOKIES.
seed_login() {
	echo "Logging in as $EMAIL"
	curl -sS -f -c "$COOKIES" "$API/setup/status" >/dev/null
	call POST /auth/login "$(jq -n --arg e "$EMAIL" --arg p "$PASSWORD" '{email:$e,password:$p}')" >/dev/null
}

# seed_org_id <name> <slug>: prints the org's ID, creating the org first when it does not exist.
seed_org_id() {
	local name="$1" slug="$2" org_id
	org_id=$(call GET /orgs | jq -r --arg s "$slug" '.[] | select(.slug == $s) | .id')
	if [[ -z "$org_id" ]]; then
		org_id=$(call POST /orgs "$(jq -n --arg n "$name" --arg s "$slug" '{name:$n,slug:$s}')" | jq -r .id)
	fi
	echo "$org_id"
}

# seed_project_create <org id> <name> <slug>: prints the new project's ID. Fails when the slug already exists, because
# a second run would double count.
seed_project_create() {
	local org_id="$1" name="$2" slug="$3" existing_id
	existing_id=$(call GET "/orgs/$org_id/projects" | jq -r --arg s "$slug" '.[] | select(.slug == $s) | .id')
	if [[ -n "$existing_id" ]]; then
		echo "Project $slug already exists in this org: the seed runs once per project and re-running would double count." >&2
		echo "To seed again, archive and delete project $existing_id, then re-run." >&2
		return 1
	fi
	call POST "/orgs/$org_id/projects" "$(jq -n --arg n "$name" --arg s "$slug" '{name:$n,slug:$s,retentionDays:365,type:"minecraft"}')" | jq -r .id
}

# seed_project_key <project id>: enables the player kind from the minecraft preset and prints a new SECRET key.
# Projects start with only the generic actor kind; the player kind comes from the preset.
seed_project_key() {
	local project_id="$1"
	call PUT "/projects/$project_id/actor-kinds/player" '{"expectedRevision":0,"preset":"minecraft"}' >/dev/null
	call POST "/projects/$project_id/api-keys" '{"name":"Minecraft seed","kind":"SECRET"}' | jq -r .key
}

# seed_server_ids <count>: prints one UUIDv7 per line. Server IDs must be UUIDv7.
seed_server_ids() {
	python3 -c '
import secrets, sys, time, uuid
for _ in range(int(sys.argv[1])):
    unix_millis = time.time_ns() // 1_000_000
    random_a = secrets.randbits(12)
    random_b = secrets.randbits(62)
    value = (unix_millis << 80) | (0x7 << 76) | (random_a << 64) | (0b10 << 62) | random_b
    print(uuid.UUID(int=value))
    time.sleep(0.002)
' "$1"
}

# seed_register_server <key> <server id> <body json>: PUT the server registration with the project key.
seed_register_server() {
	local key="$1" server_id="$2" body="$3"
	curl -sS --fail-with-body -X PUT "$API/servers/$server_id/registration" \
		-H "authorization: Bearer $key" -H 'content-type: application/json' -d "$body" >/dev/null
}

# seed_ingest <key> <batches file>: posts one JSON batch per line. A batch is rejected only if the API says so.
# Enabling the player kind starts a backfill that pauses ingest for the project (503 project_maintenance), so that
# answer is retried for up to five minutes.
seed_ingest() {
	local key="$1" batches_file="$2" batch_count=0 rejected_total=0 batch response rejected
	local ingest_response
	ingest_response="$(mktemp)"
	while IFS= read -r batch; do
		response=$(seed_post_batch "$key" "$batch" "$ingest_response" "$batch_count")
		rejected=$(jq '(.rejected // []) + (.rejected_metrics // []) | length' <<<"$response")
		if [[ "$rejected" != "0" ]]; then
			echo "  batch rejected items: $(jq -c '(.rejected // []) + (.rejected_metrics // [])' <<<"$response" | head -c 400)" >&2
			rejected_total=$((rejected_total + rejected))
		fi
		batch_count=$((batch_count + 1))
	done <"$batches_file"
	rm -f "$ingest_response"
	echo "Ingested $batch_count batches, $rejected_total rejected items"
}

# seed_post_batch <key> <batch> <response file> <batch index>: prints the ingest response for one batch.
seed_post_batch() {
	local key="$1" batch="$2" ingest_response="$3" batch_index="$4" attempt status
	for attempt in $(seq 1 60); do
		status=$(printf '%s' "$batch" | curl -sS -o "$ingest_response" -w '%{http_code}' -X POST "$API/ingest" -H "authorization: Bearer $key" -H 'content-type: application/json' --data-binary @-)
		if [[ "$status" == "503" ]] && jq -e '.code == "project_maintenance"' "$ingest_response" >/dev/null; then
			sleep 5
			continue
		fi
		if [[ "$status" != 2* ]]; then
			echo "ingest failed after $batch_index batches: HTTP $status $(cat "$ingest_response")" >&2
			exit 1
		fi
		cat "$ingest_response"
		return 0
	done
	echo "project stayed under maintenance for five minutes" >&2
	exit 1
}
