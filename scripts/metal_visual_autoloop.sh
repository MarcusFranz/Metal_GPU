#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOG_DIR="${ROOT_DIR}/.tmp/metal-visual-autoloop/logs"
SHOT_DIR="${ROOT_DIR}/.tmp/metal-visual-autoloop/shots"
mkdir -p "${LOG_DIR}" "${SHOT_DIR}"

WINDOW_TITLE_HINT="${METAL_VISUAL_WINDOW_TITLE_HINT:-RuneLite}"
MODE="${1:---once}"
INTERVAL_SECONDS="${METAL_VISUAL_INTERVAL_SECONDS:-120}"
STARTUP_TIMEOUT_SECONDS="${METAL_VISUAL_STARTUP_TIMEOUT_SECONDS:-90}"
SCENE_TIMEOUT_SECONDS="${METAL_VISUAL_SCENE_TIMEOUT_SECONDS:-45}"
PAN_HOLD_SECONDS="${METAL_VISUAL_PAN_HOLD_SECONDS:-1.3}"
MIN_DRAW_FPS="${METAL_VISUAL_MIN_DRAW_FPS:-30}"
SKIP_BUILD="${METAL_VISUAL_SKIP_BUILD:-0}"
PRESS_ENTER_LOGIN="${METAL_VISUAL_PRESS_ENTER_LOGIN:-0}"
LOGIN_USERNAME="${METAL_VISUAL_LOGIN_USERNAME:-}"
LOGIN_PASSWORD="${METAL_VISUAL_LOGIN_PASSWORD:-}"
CLICK_PLAY_NOW="${METAL_VISUAL_CLICK_PLAY_NOW:-1}"
METAL_DYLIB_PATH="${METAL_DYLIB:-${ROOT_DIR}/native/src/librunelite_metal.dylib}"

if [[ "${MODE}" != "--once" && "${MODE}" != "--watch" ]]; then
	echo "Usage: $0 [--once|--watch]"
	exit 2
fi

require_accessibility_access() {
	if osascript -e 'tell application "System Events" to tell (first application process whose frontmost is true) to get count of windows' >/dev/null 2>&1; then
		return 0
	fi

	echo "FAIL: macOS Accessibility access is required for visual automation."
	echo "Grant access to your terminal app in:"
	echo "  System Settings -> Privacy & Security -> Accessibility"
	echo "Then re-run this script."
	return 1
}

build_if_needed() {
	if [[ "${SKIP_BUILD}" == "1" ]]; then
		echo "Build: skipped (METAL_VISUAL_SKIP_BUILD=1)"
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

kill_process_tree() {
	local pid="$1"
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
}

activate_runelite_process() {
	local process_name="$1"
	osascript <<APPLESCRIPT >/dev/null
try
	tell application "${process_name}" to activate
end try
tell application "System Events"
	if exists process "${process_name}" then
		tell process "${process_name}"
			set frontmost to true
		end tell
	end if
end tell
APPLESCRIPT
}

window_process_and_bounds_csv() {
	osascript <<APPLESCRIPT
tell application "System Events"
	repeat with p in application processes
		try
			if (count of windows of p) > 0 then
				repeat with w in windows of p
					set titleText to name of w
					if titleText contains "${WINDOW_TITLE_HINT}" then
						set {xPos, yPos} to position of w
						set {wSize, hSize} to size of w
						return (name of p as text) & "," & (xPos as text) & "," & (yPos as text) & "," & (wSize as text) & "," & (hSize as text)
					end if
				end repeat
			end if
		end try
	end repeat
end tell
return ""
APPLESCRIPT
}

key_hold() {
	local process_name="$1"
	local key_code="$2"
	local hold_seconds="$3"
	osascript <<APPLESCRIPT >/dev/null
try
	tell application "${process_name}" to activate
end try
delay 0.1
tell application "System Events"
	key down (key code ${key_code})
	delay ${hold_seconds}
	key up (key code ${key_code})
end tell
APPLESCRIPT
}

press_enter() {
	local process_name="$1"
	osascript <<APPLESCRIPT >/dev/null
try
	tell application "${process_name}" to activate
end try
delay 0.1
tell application "System Events"
	key code 36
end tell
APPLESCRIPT
}

type_login_credentials() {
	local process_name="$1"
	local username="$2"
	local password="$3"
	osascript - "${process_name}" "${username}" "${password}" <<'APPLESCRIPT' >/dev/null
on run argv
	set processName to item 1 of argv
	set userName to item 2 of argv
	set passwordText to item 3 of argv
	try
		tell application processName to activate
	end try
	delay 0.2
	tell application "System Events"
		keystroke userName
		key code 48
		delay 0.15
		keystroke passwordText
		key code 36
	end tell
end run
APPLESCRIPT
}

click_absolute_point() {
	local process_name="$1"
	local x="$2"
	local y="$3"
	osascript - "${process_name}" "${x}" "${y}" <<'APPLESCRIPT' >/dev/null
on run argv
	set processName to item 1 of argv
	set xPos to (item 2 of argv) as integer
	set yPos to (item 3 of argv) as integer
	try
		tell application processName to activate
	end try
	delay 0.1
	tell application "System Events"
		click at {xPos, yPos}
	end tell
end run
APPLESCRIPT
}

click_play_now_button() {
	local process_name="$1"
	local wx="$2"
	local wy="$3"
	local ww="$4"
	local wh="$5"
	local x=$((wx + (ww / 2)))
	for percent in 72 76 80 84; do
		local y=$((wy + ((wh * percent) / 100)))
		click_absolute_point "${process_name}" "${x}" "${y}" || true
		sleep 1
	done
}

normalize_int() {
	local value="$1"
	value="${value// /}"
	if [[ -z "${value}" ]]; then
		echo "0"
		return
	fi
	awk -v v="${value}" 'BEGIN { printf "%d\n", (v + 0) }'
}

capture_window_or_fullscreen() {
	local wx="$1"
	local wy="$2"
	local ww="$3"
	local wh="$4"
	local output_file="$5"

	local nx ny nw nh
	nx="$(normalize_int "${wx}")"
	ny="$(normalize_int "${wy}")"
	nw="$(normalize_int "${ww}")"
	nh="$(normalize_int "${wh}")"

	if (( nx < 0 )); then nx=0; fi
	if (( ny < 0 )); then ny=0; fi
	if (( nw < 64 )); then nw=64; fi
	if (( nh < 64 )); then nh=64; fi

	if /usr/sbin/screencapture -x -R"${nx},${ny},${nw},${nh}" "${output_file}" 2>/dev/null; then
		return 0
	fi

	/usr/sbin/screencapture -x "${output_file}"
}

wait_for_pattern() {
	local file="$1"
	local pattern="$2"
	local timeout_seconds="$3"
	local end_time=$((SECONDS + timeout_seconds))
	while (( SECONDS < end_time )); do
		if [[ -f "${file}" ]] && rg -q "${pattern}" "${file}"; then
			return 0
		fi
		sleep 1
	done
	return 1
}

float_lt() {
	local lhs="$1"
	local rhs="$2"
	awk -v a="${lhs}" -v b="${rhs}" 'BEGIN { exit !(a < b) }'
}

run_cycle() {
	local stamp
	stamp="$(date +%Y%m%d-%H%M%S)"
	local runelite_log="${LOG_DIR}/runelite-${stamp}.log"
	local pre_shot="${SHOT_DIR}/pre-${stamp}.png"
	local post_shot="${SHOT_DIR}/post-${stamp}.png"

	echo "== Visual cycle ${stamp} =="
	require_accessibility_access || return 1
	build_if_needed

	echo "Run: launch RuneLite"
	(
		cd "${ROOT_DIR}"
		env METAL_DYLIB="${METAL_DYLIB_PATH}" ./gradlew runMetal --no-daemon >"${runelite_log}" 2>&1
	) &
	local runelite_pid=$!

	if ! wait_for_pattern "${runelite_log}" "Metal GPU startup metrics|Renderer takeover enabled" "${STARTUP_TIMEOUT_SECONDS}"; then
		kill_process_tree "${runelite_pid}"
		echo "FAIL: RuneLite startup pattern not found in ${STARTUP_TIMEOUT_SECONDS}s"
		return 1
	fi

	local process_and_bounds=""
	local wait_window_deadline=$((SECONDS + STARTUP_TIMEOUT_SECONDS))
	while (( SECONDS < wait_window_deadline )); do
		process_and_bounds="$(window_process_and_bounds_csv || true)"
		if [[ -n "${process_and_bounds}" ]]; then
			break
		fi
		sleep 1
	done
	if [[ -z "${process_and_bounds}" ]]; then
		kill_process_tree "${runelite_pid}"
		echo "FAIL: could not resolve RuneLite window bounds by title hint '${WINDOW_TITLE_HINT}'"
		return 1
	fi

	IFS=',' read -r runelite_process_name wx wy ww wh <<<"${process_and_bounds}"
	activate_runelite_process "${runelite_process_name}"
	if [[ "${CLICK_PLAY_NOW}" == "1" ]]; then
		echo "Login macro: clicking Play now region"
		click_play_now_button "${runelite_process_name}" "${wx}" "${wy}" "${ww}" "${wh}"
	fi
	if [[ -n "${LOGIN_USERNAME}" && -n "${LOGIN_PASSWORD}" ]]; then
		echo "Login macro: typing credentials from METAL_VISUAL_LOGIN_USERNAME/PASSWORD"
		type_login_credentials "${runelite_process_name}" "${LOGIN_USERNAME}" "${LOGIN_PASSWORD}"
		sleep 2
	fi
	if [[ "${PRESS_ENTER_LOGIN}" == "1" ]]; then
		echo "Login macro: pressing Enter to advance login flow"
		for _ in 1 2 3 4 5; do
			press_enter "${runelite_process_name}"
			sleep 2
		done
	fi

	if ! wait_for_pattern "${runelite_log}" "frameTick frame=.*scenePayload=1" "${SCENE_TIMEOUT_SECONDS}"; then
		echo "WARN: scenePayload=1 not observed within ${SCENE_TIMEOUT_SECONDS}s; capturing screenshots anyway"
	fi

	capture_window_or_fullscreen "${wx}" "${wy}" "${ww}" "${wh}" "${pre_shot}"

	echo "Input: camera pan right then left"
	key_hold "${runelite_process_name}" 124 "${PAN_HOLD_SECONDS}" # right arrow
	key_hold "${runelite_process_name}" 123 "${PAN_HOLD_SECONDS}" # left arrow

	capture_window_or_fullscreen "${wx}" "${wy}" "${ww}" "${wh}" "${post_shot}"

	local heartbeat
	heartbeat="$(rg "Metal GPU draw heartbeat" "${runelite_log}" | tail -n 1 || true)"
	local draw_fps
	draw_fps="$(printf '%s\n' "${heartbeat}" | sed -nE 's/.*drawFps=([0-9.]+).*/\1/p')"

	kill_process_tree "${runelite_pid}"

	if [[ -z "${heartbeat}" ]]; then
		echo "FAIL: no draw heartbeat in ${runelite_log}"
		return 1
	fi
	if [[ -z "${draw_fps}" ]]; then
		echo "FAIL: could not parse drawFps from heartbeat"
		return 1
	fi
	if float_lt "${draw_fps}" "${MIN_DRAW_FPS}"; then
		echo "FAIL: drawFps ${draw_fps} < threshold ${MIN_DRAW_FPS}"
		return 1
	fi
	if rg -q "Metal GPU frame failed|Failed to start Metal GPU backend|UnsatisfiedLinkError|hs_err_pid" "${runelite_log}"; then
		echo "FAIL: critical backend error detected in ${runelite_log}"
		return 1
	fi

	echo "PASS: drawFps=${draw_fps}"
	echo "Artifacts:"
	echo "  log: ${runelite_log}"
	echo "  pre: ${pre_shot}"
	echo "  post: ${post_shot}"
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
