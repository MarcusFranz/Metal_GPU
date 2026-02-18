#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOG_DIR="${ROOT_DIR}/.tmp/metal-autoloop"
mkdir -p "${LOG_DIR}"

MODE="${1:---once}"
INTERVAL_SECONDS="${METAL_AUTOLOOP_INTERVAL_SECONDS:-120}"
SMOKE_SECONDS="${METAL_AUTOLOOP_SMOKE_SECONDS:-12}"
RUNELITE_SECONDS="${METAL_AUTOLOOP_RUNELITE_SECONDS:-45}"
MIN_DRAW_FPS="${METAL_AUTOLOOP_MIN_DRAW_FPS:-30}"
SKIP_BUILD="${METAL_AUTOLOOP_SKIP_BUILD:-0}"
FORCE_SOLID_TEST="${METAL_AUTOLOOP_FORCE_SOLID_TEST:-0}"
EXPECT_SCENE_PAYLOAD="${METAL_AUTOLOOP_EXPECT_SCENE_PAYLOAD:-1}"
METAL_DYLIB_PATH="${METAL_DYLIB:-${ROOT_DIR}/native/src/librunelite_metal.dylib}"
EXPERIMENTAL_GPU_FLAGS="${METAL_AUTOLOOP_EXPERIMENTAL_GPU_FLAGS:-}"
REQUIRE_CALLBACK_ACTIVITY="${METAL_AUTOLOOP_REQUIRE_CALLBACK_ACTIVITY:-0}"

if [[ "${MODE}" != "--once" && "${MODE}" != "--watch" ]]; then
	echo "Usage: $0 [--once|--watch]"
	exit 2
fi

if [[ ! -f "${METAL_DYLIB_PATH}" && "${SKIP_BUILD}" == "1" ]]; then
	echo "FAIL: METAL_DYLIB does not exist and build is skipped: ${METAL_DYLIB_PATH}"
	exit 1
fi

run_with_timeout() {
	local seconds="$1"
	local log_file="$2"
	shift 2

	(
		cd "${ROOT_DIR}"
		"$@" >"${log_file}" 2>&1 &
		local pid=$!
		local deadline=$((SECONDS + seconds))
		while kill -0 "${pid}" 2>/dev/null && (( SECONDS < deadline )); do
			sleep 1
		done

		if kill -0 "${pid}" 2>/dev/null; then
			kill "${pid}" 2>/dev/null || true
			pkill -TERM -P "${pid}" 2>/dev/null || true
			sleep 2
		fi
		if kill -0 "${pid}" 2>/dev/null; then
			kill -9 "${pid}" 2>/dev/null || true
			pkill -KILL -P "${pid}" 2>/dev/null || true
		fi
		wait "${pid}" 2>/dev/null || true
	)
}

build_all() {
	if [[ "${SKIP_BUILD}" == "1" ]]; then
		echo "Build: skipped (METAL_AUTOLOOP_SKIP_BUILD=1)"
		return 0
	fi

	echo "Build: native dylib"
	(
		cd "${ROOT_DIR}"
		./native/build_macos_arm64.sh >"${LOG_DIR}/build-native.log" 2>&1
	)

	echo "Build: gradle classes"
	(
		cd "${ROOT_DIR}"
		./gradlew classes testClasses --no-daemon >"${LOG_DIR}/build-gradle.log" 2>&1
	)
}

require_log_pattern() {
	local log_file="$1"
	local pattern="$2"
	local label="$3"
	if ! rg -q "${pattern}" "${log_file}"; then
		echo "FAIL: ${label} (pattern '${pattern}' not found in ${log_file})"
		return 1
	fi
	return 0
}

reject_log_pattern() {
	local log_file="$1"
	local pattern="$2"
	local label="$3"
	if rg -q "${pattern}" "${log_file}"; then
		echo "FAIL: ${label} (pattern '${pattern}' found in ${log_file})"
		return 1
	fi
	return 0
}

float_lt() {
	local lhs="$1"
	local rhs="$2"
	awk -v a="${lhs}" -v b="${rhs}" 'BEGIN { exit !(a < b) }'
}

run_cycle() {
	local stamp
	stamp="$(date +%Y%m%d-%H%M%S)"
	local smoke_log="${LOG_DIR}/smoke-${stamp}.log"
	local runelite_log="${LOG_DIR}/runelite-scene-${stamp}.log"

	echo "== Metal autoloop cycle ${stamp} =="
	build_all

	echo "Run: smoke harness (${SMOKE_SECONDS}s)"
	run_with_timeout "${SMOKE_SECONDS}" "${smoke_log}" \
		env METAL_DYLIB="${METAL_DYLIB_PATH}" ./gradlew runMetalSmoke --no-daemon

	require_log_pattern "${smoke_log}" "Smoke harness started" "Smoke harness did not start" || return 1
	require_log_pattern "${smoke_log}" "Initialized backend" "Smoke harness failed to initialize backend" || return 1
	reject_log_pattern "${smoke_log}" "Failed to initialize backend|RenderBackendException|UnsatisfiedLinkError" \
		"Smoke harness reported backend/link failure" || return 1

	run_runelite() {
		local log_file="$1"
		local run_seconds="$2"
		local solid_mode="$3"
		local -a run_env=(
			"METAL_DYLIB=${METAL_DYLIB_PATH}"
			"RUNELITE_METAL_SCENE_BASELINE=0"
		)
		if [[ "${solid_mode}" == "1" ]]; then
			run_env+=("RUNELITE_METAL_SOLID_TEST=1")
		else
			run_env+=("RUNELITE_METAL_SOLID_TEST=0")
		fi
		if [[ -n "${EXPERIMENTAL_GPU_FLAGS}" ]]; then
			run_env+=("RUNELITE_METAL_EXPERIMENTAL_GPU_FLAGS=${EXPERIMENTAL_GPU_FLAGS}")
		fi

		run_with_timeout "${run_seconds}" "${log_file}" \
			env "${run_env[@]}" ./gradlew runMetal --no-daemon
	}

	if [[ "${FORCE_SOLID_TEST}" == "1" ]]; then
		echo "Run: RuneLite solid-test mode (${RUNELITE_SECONDS}s)"
		run_runelite "${runelite_log}" "${RUNELITE_SECONDS}" "1"
	else
		echo "Run: RuneLite scene mode (${RUNELITE_SECONDS}s)"
		run_runelite "${runelite_log}" "${RUNELITE_SECONDS}" "0"
	fi

	require_log_pattern "${runelite_log}" "Renderer takeover enabled" "Renderer takeover not enabled" || return 1
	require_log_pattern "${runelite_log}" "Metal GPU draw heartbeat" "No draw heartbeat emitted" || return 1
	reject_log_pattern "${runelite_log}" "Metal GPU frame failed|Failed to start Metal GPU backend|UnsatisfiedLinkError|hs_err_pid" \
		"RuneLite run reported a critical backend failure" || return 1
	if [[ "${FORCE_SOLID_TEST}" == "1" ]]; then
		require_log_pattern "${runelite_log}" "Solid color visibility test active" "Solid-test override not active" || return 1
	elif [[ "${EXPECT_SCENE_PAYLOAD}" == "1" ]]; then
		require_log_pattern "${runelite_log}" "scenePayload=1" "No in-game native scene payload observed (likely not logged in)" || return 1
	fi

	local heartbeat_line
	heartbeat_line="$(rg "Metal GPU draw heartbeat" "${runelite_log}" | tail -n 1)"
	local draw_fps
	draw_fps="$(printf '%s\n' "${heartbeat_line}" | sed -nE 's/.*drawFps=([0-9.]+).*/\1/p')"
	if [[ -z "${draw_fps}" ]]; then
		echo "FAIL: Could not parse drawFps from heartbeat"
		return 1
	fi
	if float_lt "${draw_fps}" "${MIN_DRAW_FPS}"; then
		echo "FAIL: drawFps ${draw_fps} < threshold ${MIN_DRAW_FPS}"
		return 1
	fi

	local scene_vtx
	scene_vtx="$(printf '%s\n' "${heartbeat_line}" | sed -nE 's/.*sceneVtx=([0-9]+).*/\1/p')"
	if [[ "${FORCE_SOLID_TEST}" != "1" && "${EXPECT_SCENE_PAYLOAD}" == "1" ]]; then
		if [[ -z "${scene_vtx}" || "${scene_vtx}" == "0" ]]; then
			echo "FAIL: sceneVtx was zero in scene-mode heartbeat"
			return 1
		fi
	fi

	if [[ "${REQUIRE_CALLBACK_ACTIVITY}" == "1" ]]; then
		require_log_pattern "${runelite_log}" "callbackMode=callback" \
			"Callback mode was not active during run" || return 1
		local pre_scene_max
		pre_scene_max="$(rg "Metal GPU scene callback summary" "${runelite_log}" \
			| sed -nE 's/.*preSceneDraw=([0-9]+).*/\1/p' \
			| sort -nr | head -n 1)"
		local draw_pass_max
		draw_pass_max="$(rg "Metal GPU scene callback summary" "${runelite_log}" \
			| sed -nE 's/.*drawPass=([0-9]+).*/\1/p' \
			| sort -nr | head -n 1)"
		pre_scene_max="${pre_scene_max:-0}"
		draw_pass_max="${draw_pass_max:-0}"
		if (( pre_scene_max <= 0 || draw_pass_max <= 0 )); then
			echo "FAIL: callback activity missing (preSceneDraw=${pre_scene_max} drawPass=${draw_pass_max})"
			return 1
		fi
	fi

	local health_line
	health_line="$(rg "drawableNil=|health_summary" "${runelite_log}" | tail -n 1 || true)"
	local drawable_nil
	local invalid_payload
	drawable_nil="$(printf '%s\n' "${health_line}" | sed -nE 's/.*drawableNil=([0-9]+).*/\1/p')"
	invalid_payload="$(printf '%s\n' "${health_line}" | sed -nE 's/.*invalidPayload=([0-9]+).*/\1/p')"

	echo "PASS: drawFps=${draw_fps} sceneVtx=${scene_vtx:-n/a} drawableNil=${drawable_nil:-n/a} invalidPayload=${invalid_payload:-n/a}"
	echo "Logs:"
	echo "  ${smoke_log}"
	echo "  ${runelite_log}"
}

if [[ "${MODE}" == "--once" ]]; then
	run_cycle
	exit 0
fi

while true; do
	cycle_start="$(date +%s)"
	if ! run_cycle; then
		echo "Cycle result: FAIL"
	else
		echo "Cycle result: PASS"
	fi
	cycle_end="$(date +%s)"
	elapsed=$((cycle_end - cycle_start))
	sleep_for=$((INTERVAL_SECONDS - elapsed))
	if (( sleep_for > 0 )); then
		echo "Sleeping ${sleep_for}s before next cycle..."
		sleep "${sleep_for}"
	fi
done
