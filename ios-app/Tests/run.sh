#!/bin/bash
# Logic tests without a device: bash ios-app/Tests/run.sh (macOS, or Linux with a Swift toolchain in SWIFTC)
set -e
cd "$(dirname "$0")/.."
OUT="$(mktemp -d)"
"${SWIFTC:-swiftc}" -swift-version 5 -o "$OUT/tests" \
  Shared/Models/*.swift Shared/Engine/*.swift Shared/IPC/LiveBridgePayload.swift Shared/Hud/*.swift \
  Shared/Vision/DraftReadings.swift Shared/Vision/DraftStateTracker.swift \
  $(ls Shared/Live/*.swift 2>/dev/null) Tests/*.swift
SLES_RESOURCES="$PWD/Resources" "$OUT/tests"
rm -rf "$OUT"
