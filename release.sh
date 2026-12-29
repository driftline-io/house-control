#!/usr/bin/env bash
# Build signed release APK(s) and OTA version manifests for House Console.
#
# Editions:
#   kiosk  -> house.apk + version.json
#             Full wall-tablet build (includes Kiosk Mode, Notification Listener for YouTube Music
#             Now Playing, Device Admin Lock Task, and front-camera motion wake).
#   phone  -> house-phone.apk + version-phone.json
#             Play Protect Enhanced Fraud Protection-safe phone build (omits Notification Listener,
#             Device Admin, Home launcher alias, and kiosk camera/secure-settings permissions so it
#             installs cleanly via browser download links and self-updates via OTA).
#   wear   -> house-wear.apk + version-wear.json
#             Standalone Wear OS companion watch APK (shares applicationId & signing key for
#             automatic Wearable Data Layer sync, plus Tiles & Watch Face Complications).
#   tv     -> house-tv.apk + version-tv.json
#             Standalone Google TV / Android TV 10-foot living-room APK (QR phone pairing,
#             D-pad navigation, live camera wall, energy flow, & native DreamService screensaver).
#   both   -> builds and publishes kiosk, phone, wear, AND tv editions (default).
#
# Usage:
#   ./release.sh [--both | --all | --kiosk | --phone | --wear | --tv | --edition <both|all|kiosk|phone|wear|tv>]
#                [--out <dir>] [--vc <versionCode>] [--debug] [-h|--help]

set -euo pipefail
cd "$(dirname "$0")"
[ -f ./env.sh ] && . ./env.sh

EDITION="both"
OUT_DIR="${HOUSE_RELEASE_DIR:-./dist}"
VC=""
WITH_DEBUG=0

usage() {
  cat <<'EOF'
Usage: ./release.sh [options]

Options:
  --edition <both|all|kiosk|phone|wear|tv>  Which edition(s) to build (default: all)
  --both | --all                            Build house.apk, house-phone.apk, house-wear.apk, and house-tv.apk (default)
  --kiosk                                   Build wall-tablet kiosk edition only (house.apk)
  --phone                                   Build phone edition only (house-phone.apk)
  --play-aab                                Build store-clean signed AAB (app-phoneStore-release.aab, no self-updater)
  --wear                                    Build Wear OS watch edition only (house-wear.apk)
  --tv                                      Build Google TV / Android TV edition only (house-tv.apk)
  --out <dir>                            Output directory (default: $HOUSE_RELEASE_DIR or ./dist)
  --vc <number>                          Override versionCode (default: minutes since 2026-01-01)
  --debug                                Also build matching debug APK(s)
  -h, --help                             Show this help message

Examples:
  ./release.sh                              # Build both editions into $HOUSE_RELEASE_DIR or ./dist
  ./release.sh --phone --out ./releases     # Build Play-Protect-safe phone APK only
  ./release.sh --kiosk --out /srv/app       # Build wall-tablet kiosk APK only
  ./release.sh --both --debug               # Build release + debug APKs for both editions
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --both|--all) EDITION="both" ;;
    --kiosk) EDITION="kiosk" ;;
    --phone) EDITION="phone" ;;
    --play-aab) EDITION="play-aab" ;;
    --wear) EDITION="wear" ;;
    --tv) EDITION="tv" ;;
    --edition)
      [ $# -ge 2 ] || { echo "Error: --edition requires a value (both|all|kiosk|phone|wear|tv)" >&2; exit 2; }
      EDITION="$2"
      shift
      ;;
    --out)
      [ $# -ge 2 ] || { echo "Error: --out requires a directory path" >&2; exit 2; }
      OUT_DIR="$2"
      shift
      ;;
    --vc)
      [ $# -ge 2 ] || { echo "Error: --vc requires a positive integer" >&2; exit 2; }
      VC="$2"
      shift
      ;;
    --debug) WITH_DEBUG=1 ;;
    -h|--help) usage; exit 0 ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
  shift
done

case "$EDITION" in
  both|all|kiosk|phone|play-aab|wear|tv)
    [ "$EDITION" = "all" ] && EDITION="both"
    ;;
  *)
    echo "Error: invalid edition '$EDITION' (expected: both, all, kiosk, phone, play-aab, wear, or tv)" >&2
    exit 2
    ;;
esac

if [ -z "$VC" ]; then
  # Portable UTC epoch calculation (avoids GNU local-TZ `date -d` drift across DST)
  VC="$(python3 -c 'import datetime, time; base=datetime.datetime(2026,1,1,tzinfo=datetime.timezone.utc).timestamp(); print(int((time.time()-base)//60))')"
fi

# Fail fast if release signing keystore is missing
if [ -f local.properties ]; then
  KS_PROPS="$(grep -E '^app\.keystoreProperties=' local.properties | head -n1 | cut -d= -f2- || true)"
  if [ -z "$KS_PROPS" ] || [ ! -f "$KS_PROPS" ]; then
    echo "Error: release signing keystoreProperties missing or unreadable ($KS_PROPS)" >&2
    exit 1
  fi
fi

TASKS=()
if [ "$EDITION" = "play-aab" ]; then
  TASKS+=(":app:bundlePhoneStoreRelease")
fi
if [ "$EDITION" = "both" ] || [ "$EDITION" = "kiosk" ]; then
  TASKS+=(":app:assembleKioskRelease" ":launcher:assembleRelease")
  [ "$WITH_DEBUG" -eq 1 ] && TASKS+=(":app:assembleKioskDebug")
fi
if [ "$EDITION" = "both" ] || [ "$EDITION" = "phone" ]; then
  TASKS+=(":app:assemblePhoneRelease")
  [ "$WITH_DEBUG" -eq 1 ] && TASKS+=(":app:assemblePhoneDebug")
fi
if [ "$EDITION" = "both" ] || [ "$EDITION" = "wear" ]; then
  TASKS+=(":wear:assembleRelease")
  [ "$WITH_DEBUG" -eq 1 ] && TASKS+=(":wear:assembleDebug")
fi
if [ "$EDITION" = "both" ] || [ "$EDITION" = "tv" ]; then
  TASKS+=(":tv:assembleRelease")
  [ "$WITH_DEBUG" -eq 1 ] && TASKS+=(":tv:assembleDebug")
fi

echo "Building edition=$EDITION versionCode=$VC (tasks: ${TASKS[*]})..."
./gradlew "${TASKS[@]}" -Pvc="$VC" --console=plain

mkdir -p "$OUT_DIR"
STAMP="$(date -u +%FT%TZ)"

archive_mapping() {
  local src="$1"
  local tag="$2"
  if [ -f "$src" ]; then
    mkdir -p "$OUT_DIR/mappings/$VC"
    cp "$src" "$OUT_DIR/mappings/$VC/$tag-mapping.txt"
  fi
}

publish_apk() {
  local src="$1"
  local apk_name="$2"
  local manifest_name="$3"
  local version_name="$4"
  if [ ! -f "$src" ]; then
    echo "Error: expected APK not found at $src" >&2
    exit 1
  fi
  cp "$src" "$OUT_DIR/$apk_name.tmp"
  mv "$OUT_DIR/$apk_name.tmp" "$OUT_DIR/$apk_name"
  local sha
  sha="$(sha256sum "$OUT_DIR/$apk_name" | awk '{print $1}')"
  local sig_field=""
  if [ -n "${HOUSE_OTA_ED25519_KEY:-}" ] && [ -f "$HOUSE_OTA_ED25519_KEY" ]; then
    local sig
    sig="$(printf '%s|%s|%s|%s' "$VC" "$version_name" "$apk_name" "$sha" | openssl pkeyutl -sign -inkey "$HOUSE_OTA_ED25519_KEY" -rawin | base64 -w0)"
    sig_field=",\"sig\":\"$sig\""
  fi
  printf '{"versionCode":%d,"versionName":"%s","apk":"%s","sha256":"%s","at":"%s"%s}\n' \
    "$VC" "$version_name" "$apk_name" "$sha" "$STAMP" "$sig_field" > "$OUT_DIR/$manifest_name.tmp"
  mv "$OUT_DIR/$manifest_name.tmp" "$OUT_DIR/$manifest_name"
  echo "Published $apk_name ($version_name, $(du -h "$OUT_DIR/$apk_name" | cut -f1), sha256=${sha:0:12}…) -> $OUT_DIR/$manifest_name"
}

if [ "$EDITION" = "play-aab" ]; then
  AAB_SRC="app/build/outputs/bundle/phoneStoreRelease/app-phoneStore-release.aab"
  if [ ! -f "$AAB_SRC" ]; then
    echo "Error: expected AAB not found at $AAB_SRC" >&2
    exit 1
  fi
  cp "$AAB_SRC" "$OUT_DIR/house-phone-play-$VC.aab.tmp"
  mv "$OUT_DIR/house-phone-play-$VC.aab.tmp" "$OUT_DIR/house-phone-play-$VC.aab"
  archive_mapping "app/build/outputs/mapping/phoneStoreRelease/mapping.txt" "phoneStore"
  echo "Published house-phone-play-$VC.aab ($(du -h "$OUT_DIR/house-phone-play-$VC.aab" | cut -f1)) + archived R8 mapping"
fi

if [ "$EDITION" = "both" ] || [ "$EDITION" = "kiosk" ]; then
  archive_mapping "app/build/outputs/mapping/kioskRelease/mapping.txt" "kiosk"
  publish_apk \
    "app/build/outputs/apk/kiosk/release/app-kiosk-release.apk" \
    "house.apk" \
    "version.json" \
    "0.27.$VC"
  if [ -f "launcher/build/outputs/apk/release/launcher-release.apk" ]; then
    cp "launcher/build/outputs/apk/release/launcher-release.apk" "$OUT_DIR/house-launcher.apk.tmp"
    mv "$OUT_DIR/house-launcher.apk.tmp" "$OUT_DIR/house-launcher.apk"
    echo "Published house-launcher.apk (1.0.$VC, $(du -h "$OUT_DIR/house-launcher.apk" | cut -f1))"
  fi
fi

if [ "$EDITION" = "both" ] || [ "$EDITION" = "phone" ]; then
  archive_mapping "app/build/outputs/mapping/phoneRelease/mapping.txt" "phone"
  publish_apk \
    "app/build/outputs/apk/phone/release/app-phone-release.apk" \
    "house-phone.apk" \
    "version-phone.json" \
    "0.27.$VC-phone"
fi

if [ "$EDITION" = "both" ] || [ "$EDITION" = "wear" ]; then
  publish_apk \
    "wear/build/outputs/apk/release/wear-release.apk" \
    "house-wear.apk" \
    "version-wear.json" \
    "0.27.$VC-wear"
fi

if [ "$EDITION" = "both" ] || [ "$EDITION" = "tv" ]; then
  publish_apk \
    "tv/build/outputs/apk/release/tv-release.apk" \
    "house-tv.apk" \
    "version-tv.json" \
    "0.27.$VC-tv"
fi
