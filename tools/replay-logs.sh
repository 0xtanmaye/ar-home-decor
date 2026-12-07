#!/usr/bin/env bash
# Replay AR session recordings one after another and save each replay's log, to compare a change
# with the build before it (see compare-replays.py). Nothing is captured from the screen.
#
# Replays are not identical run to run (ARCore recomputes tracking, planes and depth), so replay
# each recording a few times, with the same recordings for both builds.
#
# Needs a debug build, an unlocked phone that is free to use, and the recordings on the phone or
# on this machine (they are copied over if missing). Stops if the app leaves the foreground.
#
# --stop-after-mark S ends each replay S seconds after the recording's last marked problem
# (see recording-marks.py) instead of at its end; recordings without marks play to the end. A
# replay must start at the beginning, where ARCore builds its map, but what follows the last mark
# is usually not what is being checked, and long recordings take minutes.
#
# Usage: tools/replay-logs.sh [--times N] [--stop-after-mark S] <output-dir> <recording.mp4>...
set -euo pipefail
here="$(dirname "${BASH_SOURCE[0]}")"
source "$here/adb-common.sh"

usage="usage: replay-logs.sh [--times N] [--stop-after-mark S] <output-dir> <recording.mp4>..."
times=1
after_mark=""
while [[ "${1:-}" == --* ]]; do
    case "$1" in
        --times) times="${2:?$usage}"; shift 2 ;;
        --stop-after-mark) after_mark="${2:?$usage}"; shift 2 ;;
        *) echo "$usage" >&2; exit 1 ;;
    esac
done
out="${1:?$usage}"
shift
[[ $# -gt 0 ]] || { echo "$usage" >&2; exit 1; }
mkdir -p "$out"

tags=(ArStats:I ArEvents:I ArPlanes:I ArSurfaces:I ArWalls:I ArRecording:I ArActivity:I ArRenderer:I AndroidRuntime:E)
max_wait_seconds=600
quiet_seconds=30

for recording in "$@"; do
    name="$(basename "$recording" .mp4)"
    # Seconds of the recording to replay, or empty for all of it.
    until_seconds=""
    if [[ -n "$after_mark" && -f "$recording" ]]; then
        last_mark="$(python3 "$here/recording-marks.py" "$recording" | tail -1)"
        if [[ -n "$last_mark" ]]; then
            until_seconds="$(python3 -c "import math; print(math.ceil($last_mark + $after_mark))")"
        fi
    fi
    for run in $(seq 1 "$times"); do
        log="$out/$name-$run.log"
        # Only lines from now on: the phone's clock, quoted as one command for the phone's shell.
        since="$("$adb" shell "date '+%m-%d %H:%M:%S.000'" | tr -d '\r')"
        "$adb" logcat -v time -T "$since" -s "${tags[@]}" > "$log" &
        logger=$!
        "$here/play-recording.sh" "$recording"
        sleep 3 # let the app reach the foreground
        result="timed out"
        last_size=-1
        quiet=0
        started=""
        for _ in $(seq "$max_wait_seconds"); do
            if grep -q "playback finished" "$log"; then
                result="done"
                break
            fi
            # The app logs ArStats once a second from the start of the replay.
            if [[ -z "$started" ]] && grep -q "I/ArStats" "$log"; then started=$(date +%s); fi
            if [[ -n "$until_seconds" && -n "$started" && $(($(date +%s) - started)) -ge "$until_seconds" ]]; then
                result="done (stopped ${after_mark} s after the last mark, at ${until_seconds} s)"
                break
            fi
            if [[ "$(foreground_package)" != "$app" ]]; then
                result="stopped: $app left the foreground"
                break
            fi
            # The app logs every second while it plays: a quiet log means it stopped some other way.
            size=$(wc -c < "$log")
            if [[ "$size" == "$last_size" ]]; then quiet=$((quiet + 1)); else quiet=0; fi
            last_size=$size
            if [[ "$quiet" -ge "$quiet_seconds" ]]; then
                result="done (no log lines for ${quiet_seconds} s)"
                break
            fi
            sleep 1
        done
        sleep 2
        kill "$logger" 2>/dev/null || true
        echo "$name run $run: $result ($(wc -l < "$log") log lines)"
        [[ "$result" == done* ]] || exit 1
    done
done
