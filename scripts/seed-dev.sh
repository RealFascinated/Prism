#!/usr/bin/env bash
# Seeds a Prism instance with demo data: one instance admin, two orgs, several projects, a week of
# events and metrics, a dashboard with every panel type, members, invites, API keys and access tokens.
# Usage: scripts/seed-dev.sh [api-base-url]   (default http://localhost:8081, the seeded instance)
# Start that instance first: see docs/dev.md "Seeded instance". Safe to re-run only on a fresh database.
# Credentials are printed and written to $SEED_CREDENTIALS_FILE (default ./seed-credentials.txt).
set -euo pipefail

API="${1:-http://localhost:8081}/api/v1"
MAILPIT="${MAILPIT_URL:-http://localhost:8025}"
CREDENTIALS_FILE="${SEED_CREDENTIALS_FILE:-seed-credentials.txt}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCHEMA_VERSION=$(jq -r '.properties.schema_version.const' "$ROOT/backend/src/main/resources/dashboard/definition.schema.json")
ADMIN_EMAIL="dev@prism.test"
PASSWORD="prism-dev-password"
COOKIES="$(mktemp)"
trap 'rm -f "$COOKIES"' EXIT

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

echo "Creating instance admin"
curl -sS -f -c "$COOKIES" "$API/setup/status" >/dev/null
call POST /setup "$(jq -n --arg e "$ADMIN_EMAIL" --arg p "$PASSWORD" '{email:$e,password:$p,displayName:"Dev Admin"}')" >/dev/null
call POST /auth/login "$(jq -n --arg e "$ADMIN_EMAIL" --arg p "$PASSWORD" '{email:$e,password:$p}')" >/dev/null

create_org() {
	call POST /orgs "$(jq -n --arg n "$1" --arg s "$2" '{name:$n,slug:$s}')" | jq -r .id
}

create_project() {
	call POST "/orgs/$1/projects" "$(jq -n --arg n "$2" --arg s "$3" '{name:$n,slug:$s,retentionDays:365}')" | jq -r .id
}

ACME=$(create_org "Acme Analytics" acme)
SIDE=$(create_org "Side Projects" side-projects)
declare -A PROJECTS
PROJECTS[web-app]=$(create_project "$ACME" "Web App" web-app)
PROJECTS[mobile-app]=$(create_project "$ACME" "Mobile App" mobile-app)
PROJECTS[docs-site]=$(create_project "$ACME" "Docs Site" docs-site)
PROJECTS[long-name]=$(create_project "$ACME" "Internal Tools Dashboard For The Whole Operations Team" internal-tools)
PROJECTS[blog]=$(create_project "$SIDE" "Personal Blog" blog)
PROJECTS[hobby]=$(create_project "$SIDE" "Hobby Game" hobby-game)

NOW_MS=$(($(date +%s) * 1000))

# ingest <project-id> <event-count> <seed-offset>: spreads events across the last 7 days, 500 per batch.
ingest_events() {
	local project_id="$1" total="$2" key batch
	key=$(call POST "/projects/$project_id/api-keys" '{"name":"Seed ingest","kind":"SECRET"}' | jq -r .key)
	for ((offset = 0; offset < total; offset += 500)); do
		batch=$(jq -n --arg bid "$(cat /proc/sys/kernel/random/uuid)" --argjson now "$NOW_MS" --argjson from "$offset" --argjson count "$((total - offset < 500 ? total - offset : 500))" --argjson total "$total" '
			def names: ["page_view","page_view","page_view","signup","purchase","click","search"];
			def plans: ["free","pro","team"];
			def countries: ["GB","US","DE","FR","JP","BR"];
			{batch_id: $bid,
			 sent_at: ($now / 1000 | todate),
			 events: [range($from; $from + $count) as $n | {
				event_name: names[$n % 7],
				timestamp: (($now - (($n * 7919) % (7 * 86400000))) / 1000 | floor | todate),
				value: (($n * 37) % 100),
				actor_kind: "actor",
				actor_id: "user-\($n % 240)",
				properties: {plan: plans[$n % 3], country: countries[$n % 6], path: "/page/\($n % 12)", amount: (($n * 13) % 200)}
			 }]}')
		curl -sS -f -X POST "$API/ingest" -H "authorization: Bearer $key" -H 'content-type: application/json' --data-binary @- >/dev/null <<<"$batch"
	done
	echo "$key"
}

# ingest_metrics <secret-key>: hourly counter, gauge and histogram points for 7 days.
ingest_metrics() {
	local key="$1" hour batch
	for ((day = 0; day < 7; day++)); do
		batch=$(jq -n --arg bid "$(cat /proc/sys/kernel/random/uuid)" --argjson now "$NOW_MS" --argjson day "$day" '
			def point($kind; $name; $labels; $hour): ($now - ($day * 86400000) - ($hour * 3600000)) as $end |
				{name: $name, kind: $kind, labels: $labels, start: ($end - 3600000), end: $end};
			{batch_id: $bid, sent_at: ($now / 1000 | todate),
			 metrics: [range(24) as $hour |
				(point("counter"; "http_requests_total"; {route: "/api/events", status: "200"}; $hour) + {value: (1200 + ($hour * 53) % 400)}),
				(point("counter"; "http_requests_total"; {route: "/api/events", status: "500"}; $hour) + {value: (($hour * 7) % 15)}),
				(point("counter"; "http_requests_total"; {route: "/api/login", status: "200"}; $hour) + {value: (80 + ($hour * 11) % 40)}),
				(point("gauge"; "queue_depth"; {queue: "ingest"}; $hour) + {value: (20 + ($hour * 17) % 60)}),
				(point("gauge"; "queue_depth"; {queue: "mail"}; $hour) + {value: (($hour * 5) % 12)}),
				(point("histogram"; "request_duration_ms"; {route: "/api/events"}; $hour) + {histogram: {count: 100, sum: 4200, min: 8, max: 190, zero: 0, buckets: {"105": 40, "120": 35, "140": 20, "160": 5}}})
			 ]}')
		curl -sS -f -X POST "$API/ingest" -H "authorization: Bearer $key" -H 'content-type: application/json' --data-binary @- >/dev/null <<<"$batch"
	done
}

echo "Ingesting events and metrics"
KEY_WEB=$(ingest_events "${PROJECTS[web-app]}" 4000)
ingest_metrics "$KEY_WEB"
ingest_events "${PROJECTS[mobile-app]}" 1500 >/dev/null
ingest_events "${PROJECTS[docs-site]}" 800 >/dev/null
ingest_events "${PROJECTS[long-name]}" 300 >/dev/null
ingest_events "${PROJECTS[blog]}" 400 >/dev/null
call POST "/projects/${PROJECTS[web-app]}/api-keys" '{"name":"Browser snippet","kind":"PUBLIC","allowedOrigins":["https://example.com"]}' >/dev/null

echo "Creating dashboard with every panel type"
DASHBOARD=$(jq -n --argjson schema_version "$SCHEMA_VERSION" '{
	name: "Everything",
	definition: {
		schema_version: $schema_version,
		time: {from: "now-7d", to: "now"},
		refresh: "off",
		variables: [],
		panels: [
			{id: "events_row", title: "Events", type: "row", collapsed: false, grid: {x: 0, y: 0, w: 24, h: 1}},
			{id: "stat", title: "Total events", type: "stat", grid: {x: 0, y: 1, w: 6, h: 4}, query: {event_name: "page_view", aggregation: "count", interval: "auto"}, display: {reduce: "sum", format: "number"}},
			{id: "series", title: "Events over time", type: "timeseries", grid: {x: 6, y: 1, w: 18, h: 8}, query: {event_name: "page_view", aggregation: "count", group_by: ["plan"], interval: "auto"}},
			{id: "bar", title: "Events by name", type: "bar", grid: {x: 0, y: 9, w: 12, h: 8}, query: {event_name: "purchase", aggregation: "sum", property: "amount", group_by: ["country"], interval: "1d"}},
			{id: "pie", title: "Plans", type: "pie", grid: {x: 12, y: 9, w: 12, h: 8}, query: {event_name: "page_view", group_by: ["plan"], metrics: [{key: "events", aggregation: "count"}]}},
			{id: "table", title: "Countries", type: "table", grid: {x: 0, y: 17, w: 24, h: 8}, query: {event_name: "purchase", group_by: ["country"], metrics: [{key: "orders", aggregation: "count"}, {key: "revenue", aggregation: "sum", property: "amount"}]}},
			{id: "metrics_row", title: "Metrics", type: "row", collapsed: false, grid: {x: 0, y: 25, w: 24, h: 1}},
			{id: "rate", title: "Request rate", type: "timeseries", grid: {x: 0, y: 26, w: 12, h: 8}, query: {source: "metrics", metric: "http_requests_total", aggregation: "rate", per: "1m", group_by: ["status"], interval: "auto"}},
			{id: "p95", title: "p95 latency", type: "timeseries", grid: {x: 12, y: 26, w: 12, h: 8}, query: {source: "metrics", metric: "request_duration_ms", aggregation: "p95", interval: "auto"}}
		]
	}
}')
call POST "/projects/${PROJECTS[web-app]}/dashboards" "$DASHBOARD" >/dev/null || echo "  dashboard rejected: fix the definition in scripts/seed-dev.sh" >&2

echo "Creating invites, members and access tokens"
for member in alice bob; do
	call POST "/orgs/$ACME/invites" "$(jq -n --arg e "$member@prism.test" '{email:$e,orgRole:"MEMBER",projectGrants:[]}')" >/dev/null
done
call POST "/orgs/$ACME/invites" '{"email":"carol@prism.test","orgRole":"ADMIN","projectGrants":[]}' >/dev/null
accept_invite() {
	local email="$1" id token
	for _ in $(seq 30); do
		id=$(curl -sS "$MAILPIT/api/v1/search?query=to:$email" | jq -r '.messages[0].ID // empty')
		[[ -n "$id" ]] && break
		sleep 1
	done
	token=$(curl -sS "$MAILPIT/api/v1/message/$id" | jq -r '.Text' | grep -o 'token=[^ &]*' | head -1 | cut -d= -f2 | tr -d '\r\n')
	local jar xsrf
	jar=$(mktemp)
	curl -sS -f -c "$jar" "$API/setup/status" >/dev/null
	xsrf=$(awk '$6 == "XSRF-TOKEN" { print $7 }' "$jar" | tail -1)
	curl -sS --fail-with-body -X POST "$API/auth/accept-invite" -b "$jar" -H "X-XSRF-TOKEN: $xsrf" -H 'content-type: application/json' \
		-d "$(jq -n --arg t "$token" --arg n "${email%%@*}" --arg p "$PASSWORD" '{token:$t,name:$n,password:$p}')" >/dev/null
	rm -f "$jar"
}
accept_invite alice@prism.test
accept_invite bob@prism.test
call POST "/orgs/$ACME/invites" '{"email":"dave@prism.test","orgRole":"MEMBER","projectGrants":[]}' >/dev/null
call POST /user/access-tokens "$(jq -n --arg p "${PROJECTS[web-app]}" '{name:"CI read token",scopes:["dashboards:read"],projectIds:[$p],expiresInDays:90}')" >/dev/null
call POST /user/access-tokens '{"name":"Editor token","scopes":["dashboards:read","dashboards:write"]}' >/dev/null

cat >"$CREDENTIALS_FILE" <<EOF
Seeded instance: frontend http://localhost:3001, backend ${API%/api/v1}
Instance admin: $ADMIN_EMAIL / $PASSWORD
Members (same password): alice@prism.test, bob@prism.test
Pending invites: carol@prism.test, dave@prism.test (links in Mailpit $MAILPIT)
Orgs: acme (Web App, Mobile App, Docs Site, Internal Tools), side-projects (Blog, Hobby Game)
EOF
echo "Done. Credentials written to $CREDENTIALS_FILE"
