#!/usr/bin/env bash
# Records docs/demo.gif from the example app on a running emulator or device (Metro must be running).
# Every input is real: keyboard-wedge scans are injected key events, one scan is a scan-to-intent broadcast,
# and the receipt comes back from the simulated printer's ESC/POS decoder.
#
#   ADB_SERIAL=emulator-5554 ./scripts/record_demo.sh
set -euo pipefail
cd "$(dirname "$0")/.."
ADB=(adb -s "${ADB_SERIAL:-emulator-5554}")
PKG=dev.namdev.nativebridge.example
OUT=docs/demo.gif
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

# Centre of the first view whose attribute matches, from a UI dump.
center() {
  "${ADB[@]}" shell uiautomator dump /sdcard/ui.xml >/dev/null
  "${ADB[@]}" shell cat /sdcard/ui.xml | python3 -c '
import re, sys
xml, attr, value = sys.stdin.read(), sys.argv[1], sys.argv[2]
for node in re.findall(r"<node [^>]*>", xml):
    if f"{attr}=\"{value}\"" in node:
        x1, y1, x2, y2 = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", node).groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
' "$1" "$2"
}
tap() { "${ADB[@]}" shell input tap $(center "$1" "$2"); }
wedge() { "${ADB[@]}" shell input keyevent $(echo "$1" | sed 's/./KEYCODE_& /g') KEYCODE_ENTER; }
broadcast() {
  "${ADB[@]}" shell am broadcast -a "$PKG.SCAN" --es data "$1" --es symbology LABEL-TYPE-EAN13 >/dev/null
}

"${ADB[@]}" shell am force-stop "$PKG"
"${ADB[@]}" shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 8

"${ADB[@]}" shell screenrecord --bit-rate 6000000 --time-limit 40 /sdcard/demo.mp4 &
REC=$!
sleep 2
wedge 2000000000107; sleep 1.5          # keyboard-wedge scan
broadcast 2000000000206; sleep 1.5      # built-in scanner, scan to intent
wedge 2000000000404; sleep 1.2
tap text "Simulate scan"; sleep 2
tap class android.widget.Switch; sleep 1          # simulated printer runs out of paper
tap text "Print receipt"; sleep 3                 # E_PAPER_OUT, basket kept
tap class android.widget.Switch; sleep 1
tap text "Print receipt"; sleep 5                 # printed; the app scrolls to the receipt
"${ADB[@]}" shell input swipe 540 1700 540 1100 600; sleep 3
"${ADB[@]}" shell pkill -INT screenrecord || true
wait $REC || true
sleep 1
"${ADB[@]}" pull /sdcard/demo.mp4 "$TMP/demo.mp4" >/dev/null

mkdir -p docs
ffmpeg -loglevel error -y -i "$TMP/demo.mp4" \
  -vf "fps=10,scale=360:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=96[p];[b][p]paletteuse=dither=bayer:bayer_scale=4" \
  "$OUT"
echo "Wrote $OUT ($(du -h "$OUT" | cut -f1))"
