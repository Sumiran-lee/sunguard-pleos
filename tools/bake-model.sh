#!/bin/sh
# Bake Fable's procedural model and AO, verify the lossless asset, then rebuild the APK.
set -eu
REPO_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$REPO_DIR"
GRANDEUR_BAKE=1 sh gradlew :app:testDebugUnitTest --tests '*BakeModelTest*' --offline --max-workers=2 --console=plain
sh gradlew :app:assembleDebug --offline --max-workers=2 --console=plain
python3 tools/verify-model-apk.py
