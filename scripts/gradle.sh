#!/usr/bin/env bash
# Runs backend/gradlew behind a machine-wide Gradle lock so agents in different worktrees queue fairly.
#
# Usage: scripts/gradle.sh <gradlew args...>   (works from any directory, keeps gradlew's exit code)
#
# Targeted runs (`test` where every test task has a non-wildcard --tests, or compile-only tasks) take the global lock
# SHARED and one of SHARED_SLOT_COUNT machine-wide slots, so they overlap with each other up to that cap. Everything else
# (build, full test, exportOpenApi, unknown tasks or flags) takes the global lock EXCLUSIVE and no slot. A plain
# `flock "$PRISM_GRADLE_LOCK" cmd` still excludes every run. Every run also holds a per-checkout exclusive lock so two
# runs never share one build directory.
#
# Lock order is always: checkout lock, gate, shared slot (shared runs only), global lock. The gate is held from the
# start of the wait until the global lock is held, so an exclusive run waiting for the global lock is not overtaken by
# later shared runs. Slots are only taken while holding the gate and no run waits for anything while holding a slot,
# so the order cannot deadlock. The queued marker is held only while waiting: an identical command from the same
# checkout that is queued and not started makes this script exit 75. A run that has started is not a duplicate.
# All state is kernel flock state, so a killed process leaves nothing behind.

set -euo pipefail

readonly EXIT_DUPLICATE=75
readonly SHARED_SLOT_COUNT=3
readonly LOCK_FILE="${PRISM_GRADLE_LOCK:-${TMPDIR:?set TMPDIR or PRISM_GRADLE_LOCK to a path every session shares}/gradle.lock}"
readonly STATE_DIR="$LOCK_FILE.d"
readonly CHECKOUT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"

# Every exit path, including signals and usage errors, ends with this line so a waiter can match it.
print_exit_line() {
	printf 'gradle.sh: exit %s\n' "$?" >&2
}
trap print_exit_line EXIT

# child_pid is the lock helper or gradlew currently being waited on. Signals kill it and wait for it before exiting, so
# gradlew never outlives this script while it still needs the lock.
child_pid=""
handle_signal() {
	local exit_code=$1
	if [ -n "$child_pid" ]; then
		kill -TERM "$child_pid" 2>/dev/null || true
		wait "$child_pid" 2>/dev/null || true
	fi
	exit "$exit_code"
}
trap 'handle_signal 130' INT
trap 'handle_signal 129' HUP
trap 'handle_signal 143' TERM

if [ "$#" -eq 0 ]; then
	echo "usage: scripts/gradle.sh <gradlew args...>" >&2
	exit 2
fi

# Succeeds when a --tests value filters nothing (empty, or only `*` and `.`), which runs the whole test task.
is_wildcard_filter() {
	[[ "$1" =~ ^[*.]*$ ]]
}

# Prints "shared" when the arguments are a targeted run, otherwise "exclusive".
classify() {
	local argument
	local needs_filter=0
	local seen_task=0
	local pending_tests_value=0
	for argument in "$@"; do
		if [ "$pending_tests_value" -eq 1 ]; then
			pending_tests_value=0
			if is_wildcard_filter "$argument"; then
				echo exclusive
				return
			fi
			needs_filter=0
			continue
		fi
		case "$argument" in
			--tests)
				[ "$seen_task" -eq 1 ] || { echo exclusive; return; }
				pending_tests_value=1
				;;
			--tests=*)
				[ "$seen_task" -eq 1 ] || { echo exclusive; return; }
				if is_wildcard_filter "${argument#--tests=}"; then
					echo exclusive
					return
				fi
				needs_filter=0
				;;
			--rerun | -i | --info | -q | --quiet | -w | --warn | -s | --stacktrace | -S | --full-stacktrace | --console=* | --offline | --continue)
				;;
			-*)
				echo exclusive
				return
				;;
			*)
				if [ "$needs_filter" -eq 1 ]; then
					echo exclusive
					return
				fi
				case "${argument##*:}" in
					test) needs_filter=1 ;;
					compileJava | compileTestJava | classes | testClasses) ;;
					*)
						echo exclusive
						return
						;;
				esac
				seen_task=1
				;;
		esac
	done
	if [ "$seen_task" -eq 1 ] && [ "$needs_filter" -eq 0 ] && [ "$pending_tests_value" -eq 0 ]; then
		echo shared
	else
		echo exclusive
	fi
}

# File descriptors that hold a lock in this script. gradlew must not inherit them, or a Gradle daemon it starts would
# keep the lock after the build finishes.
lock_fds=()

# Blocks until the lock on file descriptor $2 is held with flock mode $1. The helper runs in the background so a
# signal can interrupt the wait; the helper dies with this script, so a killed script leaves no ghost waiter.
wait_for_lock() {
	local status=0
	setpriv --pdeathsig KILL flock "$1" "$2" <&0 &
	child_pid=$!
	wait "$child_pid" || status=$?
	child_pid=""
	if [ "$status" -ne 0 ]; then
		echo "gradle.sh: could not take the lock on fd $2 (flock exit $status)" >&2
		exit "$status"
	fi
}

# Blocks until one of the shared slots is free and takes it. Each attempt waits at most one second, so a free slot is
# found promptly and no busy loop runs.
take_shared_slot() {
	local index=0
	while ! flock -w 1 "${slot_fds[$index]}"; do
		index=$(((index + 1) % SHARED_SLOT_COUNT))
	done
}

mode="$(classify "$@")"
checkout_key="$(printf '%s' "$CHECKOUT_DIR" | sha256sum | cut -c1-16)"
command_key="$(printf '%s\0' "$@" | sha256sum | cut -c1-16)"

mkdir -p "$STATE_DIR"
exec {queued_fd}>>"$STATE_DIR/queued-$checkout_key-$command_key"
if ! flock -n -E 99 "$queued_fd"; then
	echo "gradle.sh: an identical command from $CHECKOUT_DIR is already queued and has not started; not queuing it again" >&2
	exit "$EXIT_DUPLICATE"
fi

started_at="${EPOCHREALTIME/[.,]/}"
exec {checkout_fd}>>"$STATE_DIR/checkout-$checkout_key.lock"
lock_fds+=("$checkout_fd")
wait_for_lock -x "$checkout_fd"

exec {gate_fd}>>"$STATE_DIR/gate"
wait_for_lock -x "$gate_fd"

if [ "$mode" = "shared" ]; then
	slot_fds=()
	for ((index = 0; index < SHARED_SLOT_COUNT; index++)); do
		exec {slot_fd}>>"$STATE_DIR/shared-slot-$index"
		slot_fds+=("$slot_fd")
	done
	lock_fds+=("${slot_fds[@]}")
	take_shared_slot
fi

exec {global_fd}>>"$LOCK_FILE"
lock_fds+=("$global_fd")
if [ "$mode" = "shared" ]; then
	wait_for_lock -s "$global_fd"
else
	wait_for_lock -x "$global_fd"
fi

exec {gate_fd}>&- {queued_fd}>&-

waited_ms=$(((${EPOCHREALTIME/[.,]/} - started_at) / 1000))
printf 'gradle.sh: waited %d.%d s for the gradle lock (%s)\n' "$((waited_ms / 1000))" "$(((waited_ms % 1000) / 100))" "$mode" >&2

cd "$CHECKOUT_DIR/backend"
# The subshell closes the inherited lock descriptors, then execs gradlew, so its pid is the one waited on below.
(
	for lock_fd in "${lock_fds[@]}"; do
		eval "exec ${lock_fd}>&-"
	done
	exec setpriv --pdeathsig TERM ./gradlew "$@"
) <&0 &
child_pid=$!
status=0
wait "$child_pid" || status=$?
child_pid=""
exit "$status"
