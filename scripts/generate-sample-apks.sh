#!/usr/bin/env bash
# =============================================================================
#  Generates the placeholder APKs used by the demo and test-api scripts.
#
#  APKs are gitignored on purpose (*.apk), so they are built locally instead of
#  being committed. Each file is a tiny ZIP (APKs are ZIP archives) holding a
#  text manifest. It contains no code and cannot be installed on a device; the
#  backend only stores it and computes its SHA-256, which is all the demo needs.
#
#  Usage: ./scripts/generate-sample-apks.sh [--force]
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/test-data"
FORCE=0
[[ "${1:-}" == "--force" ]] && FORCE=1

mkdir -p "$OUT"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

make_apk() {
  local name="$1" version="$2" code="$3"
  local target="$OUT/$name"
  if [[ -f "$target" && $FORCE -eq 0 ]]; then
    echo "  = $name already exists (use --force to rebuild)"
    return
  fi
  local dir="$WORK/$name"
  mkdir -p "$dir/META-INF"
  cat > "$dir/AndroidManifest.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<!-- MAQP placeholder APK: not a real Android app. -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.example.calculator"
    android:versionCode="$code"
    android:versionName="$version">
  <application android:label="Calculator (MAQP sample)" />
</manifest>
XML
  printf 'Manifest-Version: 1.0\nCreated-By: MAQP generate-sample-apks\n' > "$dir/META-INF/MANIFEST.MF"
  rm -f "$target"
  if command -v zip >/dev/null 2>&1; then
    (cd "$dir" && zip -qrX "$target" .)
  elif command -v python3 >/dev/null 2>&1; then
    python3 -c 'import shutil,sys; shutil.make_archive(sys.argv[1], "zip", sys.argv[2])' "$target.tmp" "$dir"
    mv "$target.tmp.zip" "$target"
  else
    echo "Need either 'zip' or 'python3' to build the sample APKs." >&2
    exit 1
  fi
  echo "  + $name ($(wc -c < "$target" | tr -d ' ') bytes)"
}

echo "Generating placeholder APKs in test-data/ ..."
make_apk "sample-app-v1.0.0.apk" "1.0.0" 1
make_apk "sample-app-v2.0.0.apk" "2.0.0" 2
make_apk "defect-test-app.apk"   "1.0.0-defect" 100
echo "Done."
