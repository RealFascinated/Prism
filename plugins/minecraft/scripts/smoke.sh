#!/usr/bin/env bash
# Boots pinned Paper, Folia, Velocity and Waterfall servers with this build's plugin jars and checks the plugin's runtime
# behaviour against a Prism backend. Each platform runs in its own directory under $TMPDIR; the server jars are cached there.
#
# Environment:
#   PRISM_API_KEY  secret project key the plugins register with (required)
#   PRISM_URL      Prism API base URL (default http://localhost:8080/api)
#   SMOKE_PLATFORMS  space-separated subset of "paper folia velocity bungeecord" (default: all four)
#
# Exits non-zero when any check fails. Checks that need a real player are listed in plugins/minecraft/README.md.
set -uo pipefail
# A server that exited leaves its stdin FIFO without a reader. Writing to it must fail as an error the script can
# record, not kill the script with SIGPIPE before the failure summary and stop_server run.
trap '' PIPE

readonly PLUGIN_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
readonly WORK_ROOT="${TMPDIR:?TMPDIR must be set}/prism-smoke"
readonly CACHE_DIRECTORY="$WORK_ROOT/cache"
readonly RUN_ROOT="$WORK_ROOT/run"
readonly PRISM_URL="${PRISM_URL:-http://localhost:8080/api}"
readonly PRISM_API_KEY="${PRISM_API_KEY:-}"
readonly SMOKE_PLATFORMS="${SMOKE_PLATFORMS:-paper folia velocity bungeecord}"
readonly UNREACHABLE_URL="http://127.0.0.1:9/api"
readonly INVALID_KEY="smoke-invalid-key"

# Pinned runtimes: PaperMC fill API version and build, with the SHA-256 the API reports for that build.
readonly PAPER_VERSION="1.21.11"
readonly PAPER_BUILD="133"
readonly PAPER_SHA256="2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1"
readonly FOLIA_VERSION="1.21.11"
readonly FOLIA_BUILD="14"
readonly FOLIA_SHA256="f52c408490a0225611e67907a3ca19f7e6da2c6bc899e715d5f46844e7103c39"
readonly VELOCITY_VERSION="3.4.0"
readonly VELOCITY_BUILD="566"
readonly VELOCITY_SHA256="fb599cbda6a6d01decce5e281f71f51cae7cacffcfafca32a09601f407b0583e"
readonly WATERFALL_VERSION="1.21"
readonly WATERFALL_BUILD="615"
readonly WATERFALL_SHA256="5eda8bfd0691e5088701f87020c68964299586df0faba289a634122d282d598c"

readonly READY_TIMEOUT_SECONDS=240
readonly STATUS_TIMEOUT_SECONDS=120
readonly STOP_TIMEOUT_SECONDS=120

failures=0
current_platform=""
SERVER_PID=""
SERVER_LOG=""
STATUS_COMMAND=""
RELOAD_COMMAND=""
phase_start_line=1

# Prints a result line and counts failures, so every check runs even after one fails.
record() {
	local outcome="$1"
	local description="$2"
	printf '[%s] %s: %s\n' "$current_platform" "$outcome" "$description"
	if [[ "$outcome" == "FAIL" ]]; then
		failures=$((failures + 1))
	fi
}

# Runs a command as a check and records PASS or FAIL for it.
check() {
	local description="$1"
	shift
	if "$@"; then
		record PASS "$description"
	else
		record FAIL "$description"
	fi
}

# Waits until a pattern appears in a file, the server process exits or the deadline passes.
wait_for_pattern() {
	local pattern="$1"
	local file="$2"
	local timeout_seconds="$3"
	local deadline=$((SECONDS + timeout_seconds))
	while ! grep -qE -- "$pattern" "$file" 2>/dev/null; do
		if ((SECONDS >= deadline)) || ! kill -0 "$SERVER_PID" 2>/dev/null; then
			return 1
		fi
		sleep 2
	done
}

# Sends one console line to the running server.
console() {
	printf '%s\n' "$1" >&3
}

# Starts a phase: later waits only look at log lines written after this point, so an earlier phase's status cannot pass.
mark_phase() {
	phase_start_line=$(($(wc -l <"$SERVER_LOG") + 1))
}

# Asks the plugin for its status until the wanted line shows up in this phase, since a status reply is only written when asked.
wait_for_status() {
	local pattern="$1"
	local deadline=$((SECONDS + STATUS_TIMEOUT_SECONDS))
	while ((SECONDS < deadline)); do
		console "$STATUS_COMMAND"
		sleep 4
		if tail -n +"$phase_start_line" "$SERVER_LOG" | grep -qE -- "$pattern"; then
			return 0
		fi
	done
	return 1
}


# Prints the built shadow jar of one platform, whatever version the build produced.
plugin_jar() {
	local platform="$1"
	local jars=("$PLUGIN_ROOT/$platform/build/libs/$platform-"*"-all.jar")
	if [[ ! -f "${jars[0]}" ]]; then
		return 1
	fi
	printf '%s\n' "${jars[0]}"
}

# Downloads a pinned runtime into the cache, checks its SHA-256 and prints its path.
fetch_runtime() {
	local name="$1"
	local project="$2"
	local version="$3"
	local build="$4"
	local expected_sha="$5"
	local jar="$CACHE_DIRECTORY/$name-$version-$build.jar"
	if [[ ! -f "$jar" ]]; then
		local url
		url="$(curl -fsSL --max-time 60 "https://fill.papermc.io/v3/projects/$project/versions/$version/builds/$build" |
			jq -r '.downloads["server:default"].url')" || return 1
		curl -fsSL --max-time 600 --output "$jar.part" "$url" || return 1
		mv "$jar.part" "$jar"
	fi
	local actual_sha
	actual_sha="$(sha256sum "$jar" | cut -d' ' -f1)"
	if [[ "$actual_sha" != "$expected_sha" ]]; then
		rm -f "$jar"
		echo "checksum mismatch for $name $version build $build" >&2
		return 1
	fi
	printf '%s\n' "$jar"
}

# Writes the files a Paper or Folia server needs to start offline without a world-generation wait.
write_paper_files() {
	local directory="$1"
	local port="$2"
	printf 'eula=true\n' >"$directory/eula.txt"
	cat >"$directory/server.properties" <<EOF
online-mode=false
server-port=$port
enable-query=false
enable-rcon=false
level-type=minecraft:flat
spawn-protection=0
view-distance=4
simulation-distance=4
EOF
}

# Points the plugin's config.yml at a backend and key, using the keys the config engine writes.
configure_prism() {
	local config="$1"
	local url="$2"
	local key="$3"
	local server_name="$4"
	sed -i -E \
		-e "s|^(  url: ).*|\\1\"$url\"|" \
		-e "s|^(  api-key: ).*|\\1\"$key\"|" \
		-e "s|^(  name: ).*|\\1\"$server_name\"|" "$config"
}

# Starts a server with its stdin held open on a FIFO, so console commands can be sent while it runs.
start_server() {
	local directory="$1"
	shift
	local fifo="$directory/stdin.fifo"
	mkfifo "$fifo"
	(cd "$directory" && "$@" <"$fifo" >"$SERVER_LOG" 2>&1) &
	SERVER_PID=$!
	exec 3>"$fifo"
}

# Stops the server with the platform's stop command and records how it exited.
stop_server() {
	local stop_command="$1"
	console "$stop_command"
	local deadline=$((SECONDS + STOP_TIMEOUT_SECONDS))
	while kill -0 "$SERVER_PID" 2>/dev/null && ((SECONDS < deadline)); do
		sleep 2
	done
	if kill -0 "$SERVER_PID" 2>/dev/null; then
		kill "$SERVER_PID" 2>/dev/null
		record FAIL "server exits within ${STOP_TIMEOUT_SECONDS}s of $stop_command"
		wait "$SERVER_PID" 2>/dev/null
	else
		wait "$SERVER_PID"
		local exit_code=$?
		if ((exit_code == 0)); then
			record PASS "server exits with code 0 after $stop_command"
		else
			record FAIL "server exits with code $exit_code after $stop_command"
		fi
	fi
	exec 3>&-
}

# Runs one platform end to end: boot, configure, status, reload, unreachable backend, rejected key, stop.
run_platform() {
	local platform="$1"
	local server_jar="$2"
	local plugin_jar="$3"
	local port="$4"
	current_platform="$platform"

	local directory="$RUN_ROOT/$platform"
	local data_folder
	rm -rf "$directory"
	mkdir -p "$directory/plugins"
	cp "$server_jar" "$directory/server.jar"
	cp "$plugin_jar" "$directory/plugins/"
	SERVER_LOG="$directory/server.log"

	local start_command
	local stop_command
	local ready_pattern
	case "$platform" in
	paper | folia)
		data_folder="Prism"
		write_paper_files "$directory" "$port"
		start_command=(java -Xms512M -Xmx1G -jar server.jar --nogui)
		stop_command="stop"
		ready_pattern="Done \\("
		STATUS_COMMAND="prism status"
		RELOAD_COMMAND="prism reload"
		;;
	velocity)
		data_folder="prism"
		start_command=(java -Xms256M -Xmx512M -jar server.jar)
		stop_command="shutdown"
		ready_pattern="Listening on"
		STATUS_COMMAND="prismv status"
		RELOAD_COMMAND="prismv reload"
		;;
	bungeecord)
		data_folder="Prism"
		start_command=(java -Xms256M -Xmx512M -jar server.jar)
		stop_command="end"
		ready_pattern="Listening on"
		STATUS_COMMAND="prismb status"
		RELOAD_COMMAND="prismb reload"
		;;
	esac

	local config="$directory/plugins/$data_folder/config.yml"
	start_server "$directory" "${start_command[@]}"
	check "server reaches its ready line" wait_for_pattern "$ready_pattern" "$SERVER_LOG" "$READY_TIMEOUT_SECONDS"
	check "plugin writes config.yml on first start" wait_for_pattern "^prism:" "$config" 60
	check "plugin loads without Floodgate or Geyser" bash -c "! grep -qiE 'floodgate|geyser' '$SERVER_LOG'"
	check "config.yml has the expected sections" bash -c "
		for section in prism server geo sessions collectors; do
			grep -qE \"^\$section:\" '$config' || exit 1
		done"

	configure_prism "$config" "$PRISM_URL" "$PRISM_API_KEY" "smoke-$platform"
	mark_phase
	console "$RELOAD_COMMAND"
	check "reload applies the new config" wait_for_pattern "Configuration reloaded" "$SERVER_LOG" 60
	check "status reports Exporting once a send is accepted" wait_for_status "State: Exporting"

	configure_prism "$config" "$UNREACHABLE_URL" "$PRISM_API_KEY" "smoke-$platform"
	mark_phase
	console "$RELOAD_COMMAND"
	check "unreachable backend shows a last error in status" wait_for_status "Last error: (just now|[0-9]+)"

	configure_prism "$config" "$PRISM_URL" "$INVALID_KEY" "smoke-$platform"
	mark_phase
	console "$RELOAD_COMMAND"
	check "rejected key shows a last error in status" wait_for_status "Last error: (just now|[0-9]+)"

	configure_prism "$config" "$PRISM_URL" "$PRISM_API_KEY" "smoke-$platform"
	mark_phase
	console "$RELOAD_COMMAND"
	check "restoring the key recovers to Exporting" wait_for_status "State: Exporting"

	check "API key never appears in the server log" bash -c "! grep -qF -- '$PRISM_API_KEY' '$SERVER_LOG'"
	check "no plugin errors or exceptions in the log" bash -c "! grep -E 'ERROR\\]|Exception' '$SERVER_LOG' | grep -qi prism"
	check "no abandoned-connection warnings" bash -c "! grep -q 'did not finish sending' '$SERVER_LOG'"
	check "no tick-lag warnings while idle" bash -c "! grep -q \"Can't keep up\" '$SERVER_LOG'"

	stop_server "$stop_command"
	check "shutdown logs no plugin errors" bash -c "! grep -E 'ERROR\\]|Exception' '$SERVER_LOG' | grep -qi prism"
	current_platform=""
}

main() {
	if [[ -z "$PRISM_API_KEY" ]]; then
		echo "PRISM_API_KEY is required" >&2
		exit 2
	fi
	if [[ ! "$PRISM_API_KEY" =~ ^[A-Za-z0-9._-]+$ ]]; then
		echo "PRISM_API_KEY contains characters the smoke script cannot write to config.yml" >&2
		exit 2
	fi
	mkdir -p "$CACHE_DIRECTORY" "$RUN_ROOT"

	local paper_plugin_jar velocity_plugin_jar bungeecord_plugin_jar
	paper_plugin_jar="$(plugin_jar paper)"
	velocity_plugin_jar="$(plugin_jar velocity)"
	bungeecord_plugin_jar="$(plugin_jar bungeecord)"
	if [[ ! -f "$paper_plugin_jar" || ! -f "$velocity_plugin_jar" || ! -f "$bungeecord_plugin_jar" ]]; then
		echo "Build the plugin jars first: cd plugins/minecraft && flock \"\$TMPDIR/gradle-plugins.lock\" ./gradlew build" >&2
		exit 2
	fi

	local paper_jar folia_jar velocity_jar waterfall_jar
	paper_jar="$(fetch_runtime paper paper "$PAPER_VERSION" "$PAPER_BUILD" "$PAPER_SHA256")" || exit 2
	folia_jar="$(fetch_runtime folia folia "$FOLIA_VERSION" "$FOLIA_BUILD" "$FOLIA_SHA256")" || exit 2
	velocity_jar="$(fetch_runtime velocity velocity "$VELOCITY_VERSION" "$VELOCITY_BUILD" "$VELOCITY_SHA256")" || exit 2
	waterfall_jar="$(fetch_runtime waterfall waterfall "$WATERFALL_VERSION" "$WATERFALL_BUILD" "$WATERFALL_SHA256")" || exit 2

	local platform
	for platform in $SMOKE_PLATFORMS; do
		case "$platform" in
		paper) run_platform paper "$paper_jar" "$paper_plugin_jar" 25565 ;;
		folia) run_platform folia "$folia_jar" "$paper_plugin_jar" 25566 ;;
		velocity) run_platform velocity "$velocity_jar" "$velocity_plugin_jar" 25577 ;;
		bungeecord) run_platform bungeecord "$waterfall_jar" "$bungeecord_plugin_jar" 25577 ;;
		*)
			echo "unknown platform: $platform" >&2
			exit 2
			;;
		esac
	done

	if ((failures > 0)); then
		echo "$failures check(s) failed"
		exit 1
	fi
	echo "all checks passed"
}

main "$@"
