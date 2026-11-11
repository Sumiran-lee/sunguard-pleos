#!/bin/sh
# go.sh : 내보내기 → 참고 카메라 캡처(프레임 목록) → 비교 이미지
cd /Users/minb__m/Desktop/hyundai/sunguard-pleos
if [ -z "$NOBUILD" ]; then
  out=$(GRANDEUR_WEB=1 sh ./gradlew :app:testDebugUnitTest --tests '*WebPreviewExportTest*' --console=plain -q 2>&1 | grep -v -E "^$|warning:|Note:" | head -30)
  [ -n "$out" ] && echo "$out"
fi
CHROME="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
for f in "$@"; do
  "$CHROME" --headless=new --user-data-dir="${TMPDIR:-/tmp}/web-preview-chrome" --hide-scrollbars --default-background-color=00000000 \
    --window-size=940,515 --virtual-time-budget=15000 --screenshot="tools/web-preview/shots/ref-$f.png" "http://127.0.0.1:8765/ref.html?frame=$f&scene=${SCENE:-ref}" 2>/dev/null >/dev/null
done
true
