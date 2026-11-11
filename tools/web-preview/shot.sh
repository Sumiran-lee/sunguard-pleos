#!/bin/sh
# 헤드리스 Chrome 으로 웹 미리보기 캡처: shot.sh <경로?쿼리> <출력.png> <가로> <세로>
CHROME="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
DIR="$(cd "$(dirname "$0")" && pwd)"
PROFILE="${TMPDIR:-/tmp}/web-preview-chrome"
"$CHROME" --headless=new \
  --user-data-dir="$PROFILE" --hide-scrollbars --force-device-scale-factor="${SCALE:-1}" \
  --window-size="$3,$4" --virtual-time-budget="${BUDGET:-15000}" \
  --screenshot="$DIR/shots/$2" "http://127.0.0.1:8765/$1" 2>/dev/null | grep -v -E "CVDisplayLink|allocator" 
true
