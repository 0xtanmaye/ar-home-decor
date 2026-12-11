#!/usr/bin/env bash
# Save a screenshot of the phone, only while this app is in the foreground with no notification over it.
# Usage: tools/screenshot.sh <output.png>
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/adb-common.sh"

out="${1:?usage: screenshot.sh <output.png>}"
require_app_in_foreground
"$adb" exec-out screencap -p > "$out"
# One may have appeared while the screenshot was being taken.
if notification_showing || [[ "$(foreground_package)" != "$app" ]]; then
    rm -f "$out"
    echo "Deleted the screenshot: something else was showing over the app." >&2
    exit 1
fi
echo "$out"
