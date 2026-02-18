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
WORLD_CLICK_COUNT="${METAL_VISUAL_WORLD_CLICK_COUNT:-4}"
WORLD_CLICK_DELAY_SECONDS="${METAL_VISUAL_WORLD_CLICK_DELAY_SECONDS:-0.8}"
REQUIRE_WALK_MOVES="${METAL_VISUAL_REQUIRE_WALK_MOVES:-1}"
REQUIRE_CALLBACK_ACTIVITY="${METAL_VISUAL_REQUIRE_CALLBACK_ACTIVITY:-1}"
REQUIRE_SCENE_PAYLOAD="${METAL_VISUAL_REQUIRE_SCENE_PAYLOAD:-1}"
MAX_SORTED_NODEPTH_VERTICES="${METAL_VISUAL_MAX_SORTED_NODEPTH_VERTICES:-0}"
MAX_DRAW_MS="${METAL_VISUAL_MAX_DRAW_MS:-0}"
EXPERIMENTAL_GPU_FLAGS="${METAL_VISUAL_EXPERIMENTAL_GPU_FLAGS:-1}"
SCENE_BASELINE_OVERRIDE="${METAL_VISUAL_SCENE_BASELINE:-0}"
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
	set excludedProcesses to {"Terminal", "iTerm2", "iTerm", "Warp", "Alacritty", "kitty", "WezTerm", "Code", "Codex"}
	repeat with p in application processes
		try
			set processName to (name of p as text)
			if processName is in excludedProcesses then
				-- skip terminal/editor hosts that may contain the hint text in window titles
			else
				if (count of windows of p) > 0 then
					repeat with w in windows of p
						set titleText to name of w
						if titleText contains "${WINDOW_TITLE_HINT}" then
							set {xPos, yPos} to position of w
							set {wSize, hSize} to size of w
							return processName & "," & (xPos as text) & "," & (yPos as text) & "," & (wSize as text) & "," & (hSize as text)
						end if
					end repeat
				end if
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
tell application "System Events"
	if exists process "${process_name}" then
		tell process "${process_name}" to set frontmost to true
	end if
end tell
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
tell application "System Events"
	if exists process "${process_name}" then
		tell process "${process_name}" to set frontmost to true
	end if
end tell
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
	tell application "System Events"
		if exists process processName then
			tell process processName to set frontmost to true
		end if
	end tell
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
	tell application "System Events"
		if exists process processName then
			tell process processName to set frontmost to true
		end if
	end tell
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
	local cx=$((wx + (ww / 2)))
	local x_left=$((cx - (ww / 14)))
	local x_right=$((cx + (ww / 14)))
	local x_points=("${x_left}" "${cx}" "${x_right}")
	# Login "Play Now" is usually around upper-middle of the window.
	local y_percents=(24 27 30 33 36)
	local yi=0
	while (( yi < ${#y_percents[@]} )); do
		local y=$((wy + ((wh * y_percents[yi]) / 100)))
		local xi=0
		while (( xi < ${#x_points[@]} )); do
			click_absolute_point "${process_name}" "${x_points[xi]}" "${y}" || true
			sleep 0.35
			((xi += 1))
		done
		((yi += 1))
	done
}

click_world_points() {
	local process_name="$1"
	local wx="$2"
	local wy="$3"
	local ww="$4"
	local wh="$5"
	local click_count="$6"
	local center_x=$((wx + (ww / 2)))
	local base_y=$((wy + ((wh * 58) / 100)))
	local spread=$((ww / 8))
	if (( spread < 20 )); then
		spread=20
	fi

	local i=0
	while (( i < click_count )); do
		local lane=$((i % 3))
		local offset_x=0
		if (( lane == 0 )); then
			offset_x=$((-spread / 2))
		elif (( lane == 2 )); then
			offset_x=$((spread / 2))
		fi
		local x=$((center_x + offset_x))
		local y=$((base_y + ((i / 3) * 14)))
		click_absolute_point "${process_name}" "${x}" "${y}" || true
		sleep "${WORLD_CLICK_DELAY_SECONDS}"
		((i += 1))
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

float_gt() {
	local lhs="$1"
	local rhs="$2"
	awk -v a="${lhs}" -v b="${rhs}" 'BEGIN { exit !(a > b) }'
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
	local -a run_env=(
		"METAL_DYLIB=${METAL_DYLIB_PATH}"
		"RUNELITE_METAL_SCENE_BASELINE=${SCENE_BASELINE_OVERRIDE}"
	)
	if [[ -n "${EXPERIMENTAL_GPU_FLAGS}" ]]; then
		run_env+=("RUNELITE_METAL_EXPERIMENTAL_GPU_FLAGS=${EXPERIMENTAL_GPU_FLAGS}")
	fi
	(
		cd "${ROOT_DIR}"
		env "${run_env[@]}" ./gradlew runMetal --no-daemon >"${runelite_log}" 2>&1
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
	echo "Window target process: ${runelite_process_name} (x=${wx} y=${wy} w=${ww} h=${wh})"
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
		if [[ "${REQUIRE_SCENE_PAYLOAD}" == "1" ]]; then
			kill_process_tree "${runelite_pid}"
			echo "FAIL: scenePayload=1 not observed within ${SCENE_TIMEOUT_SECONDS}s"
			return 1
		fi
		echo "WARN: scenePayload=1 not observed within ${SCENE_TIMEOUT_SECONDS}s; capturing screenshots anyway"
	fi

	capture_window_or_fullscreen "${wx}" "${wy}" "${ww}" "${wh}" "${pre_shot}"

	echo "Input: camera pan right then left"
	key_hold "${runelite_process_name}" 124 "${PAN_HOLD_SECONDS}" # right arrow
	key_hold "${runelite_process_name}" 123 "${PAN_HOLD_SECONDS}" # left arrow
	echo "Input: click world area (${WORLD_CLICK_COUNT}x)"
	click_world_points "${runelite_process_name}" "${wx}" "${wy}" "${ww}" "${wh}" "${WORLD_CLICK_COUNT}"
	sleep 2

	capture_window_or_fullscreen "${wx}" "${wy}" "${ww}" "${wh}" "${post_shot}"

	local heartbeat
	heartbeat="$(rg "Metal GPU draw heartbeat" "${runelite_log}" | tail -n 1 || true)"
	local draw_fps
	draw_fps="$(printf '%s\n' "${heartbeat}" | sed -nE 's/.*drawFps=([0-9.]+).*/\1/p')"
	local draw_ms
	draw_ms="$(printf '%s\n' "${heartbeat}" | sed -nE 's/.*drawMs=([0-9.]+).*/\1/p')"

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
	if [[ "${MAX_DRAW_MS}" != "0" && -n "${draw_ms}" ]] && float_gt "${draw_ms}" "${MAX_DRAW_MS}"; then
		echo "FAIL: drawMs ${draw_ms} > threshold ${MAX_DRAW_MS}"
		return 1
	fi
	if rg -q "Metal GPU frame failed|Failed to start Metal GPU backend|UnsatisfiedLinkError|hs_err_pid" "${runelite_log}"; then
		echo "FAIL: critical backend error detected in ${runelite_log}"
		return 1
	fi

	if [[ "${REQUIRE_CALLBACK_ACTIVITY}" == "1" ]]; then
		if ! rg -q "callbackMode=callback" "${runelite_log}"; then
			echo "FAIL: callbackMode=callback not observed"
			return 1
		fi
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
			echo "FAIL: callback summary had no activity (preSceneDraw=${pre_scene_max} drawPass=${draw_pass_max})"
			return 1
		fi
	fi

	if [[ "${REQUIRE_WALK_MOVES}" == "1" ]]; then
		if ! rg -q "walkMoves=[1-9][0-9]*|OPTION \\| option: Walk here" "${runelite_log}"; then
			echo "FAIL: no walk interaction signal found (walkMoves or Walk here option)"
			return 1
		fi
	fi

	if [[ "${MAX_SORTED_NODEPTH_VERTICES}" != "0" ]]; then
		local max_sorted_range
		max_sorted_range="$(rg "Sorted-no-depth depth-writeback enabled: vertex range=\\[[0-9]+,[0-9]+\\)" "${runelite_log}" \
			| sed -nE 's/.*vertex range=\\[([0-9]+),([0-9]+)\\).*/\1 \2/p' \
			| awk '{d=$2-$1; if (d>m) m=d} END {print m+0}')"
		max_sorted_range="${max_sorted_range:-0}"
		if (( max_sorted_range > MAX_SORTED_NODEPTH_VERTICES )); then
			echo "FAIL: sorted-no-depth vertex span ${max_sorted_range} > threshold ${MAX_SORTED_NODEPTH_VERTICES}"
			return 1
		fi
	fi

	echo "PASS: drawFps=${draw_fps} drawMs=${draw_ms:-n/a}"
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
