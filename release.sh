#!/usr/bin/env bash
# Build signed release APK(s) and OTA version manifests for House Console.
#
# Editions:
#   kiosk  -> house.apk + version.json (plus optional arm64-v8a split house-arm64-v8a.apk)
#   phone  -> house-phone.apk + version-phone.json (plus optional arm64-v8a split)
#   wear   -> house-wear.apk + version-wear.json
#   tv     -> house-tv.apk + version-tv.json
#   both   -> builds and publishes kiosk, phone, wear, AND tv editions (default).
#
# Usage:
#   ./release.sh [--both | --all | --kiosk | --phone | --play-aab | --wear | --tv | --edition <...>]
#                [--out <dir>] [--vc <versionCode>] [--debug] [--abi-splits] [--skip-preflight] [-h|--help]

set -euo pipefail
cd "$(dirname "$0")"
[ -f ./env.sh ] && . ./env.sh

APP_VERSION="$(tr -d '[:space:]' < VERSION)"
[ -n "$APP_VERSION" ] || { echo "Error: VERSION file is empty or missing" >&2; exit 1; }

EDITION="both"
OUT_DIR="${HOUSE_RELEASE_DIR:-./dist}"
VC=""
WITH_DEBUG=0
WITH_ABI_SPLITS=0
SKIP_PREFLIGHT=0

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
  --out <dir>                               Output directory (default: $HOUSE_RELEASE_DIR or ./dist)
  --vc <number>                             Override versionCode (default: minutes since 2026-01-01)
  --debug                                   Also build matching debug APK(s)
  --abi-splits                              Also emit lean arm64-v8a OTA APKs & populate manifest "abis"
  --skip-preflight                          Skip tools/preflight.py verification gate (emergency only)
  -h|--help                                 Show this help message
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
    --abi-splits) WITH_ABI_SPLITS=1 ;;
    --skip-preflight) SKIP_PREFLIGHT=1 ;;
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

if [ "$SKIP_PREFLIGHT" -eq 0 ]; then
  echo "Running mandatory preflight verification (tools/preflight.py)..."
  python3 -B tools/preflight.py
else
  echo "WARNING: skipping tools/preflight.py (--skip-preflight specified)" >&2
fi

if [ -z "$VC" ]; then
  VC="$(python3 -c 'import datetime, time; base=datetime.datetime(2026,1,1,tzinfo=datetime.timezone.utc).timestamp(); print(int((time.time()-base)//60))')"
fi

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

echo "Building version=${APP_VERSION}.${VC} edition=$EDITION (tasks: ${TASKS[*]})..."
./gradlew "${TASKS[@]}" -Pvc="$VC" --console=plain

mkdir -p "$OUT_DIR"
STAMP="$(date -u +%FT%TZ)"

sign_manifest_entry() {
  local version_name="$1"
  local apk_name="$2"
  local sha="$3"
  if [ -n "${HOUSE_OTA_ED25519_KEY:-}" ] && [ -f "$HOUSE_OTA_ED25519_KEY" ]; then
    printf '%s|%s|%s|%s' "$VC" "$version_name" "$apk_name" "$sha" | openssl pkeyutl -sign -inkey "$HOUSE_OTA_ED25519_KEY" -rawin | base64 -w0
  fi
}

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
  local abis_json="${5:-}"
  if [ ! -f "$src" ]; then
    echo "Error: expected APK not found at $src" >&2
    exit 1
  fi
  cp "$src" "$OUT_DIR/$apk_name.tmp"
  mv "$OUT_DIR/$apk_name.tmp" "$OUT_DIR/$apk_name"
  local sha
  sha="$(sha256sum "$OUT_DIR/$apk_name" | awk '{print $1}')"
  local sig
  sig="$(sign_manifest_entry "$version_name" "$apk_name" "$sha")"
  local sig_field=""
  [ -n "$sig" ] && sig_field=",\"sig\":\"$sig\""
  local abis_field=""
  [ -n "$abis_json" ] && abis_field=",\"abis\":$abis_json"
  printf '{"versionCode":%d,"versionName":"%s","apk":"%s","sha256":"%s","at":"%s"%s%s}\n' \
    "$VC" "$version_name" "$apk_name" "$sha" "$STAMP" "$sig_field" "$abis_field" > "$OUT_DIR/$manifest_name.tmp"
  mv "$OUT_DIR/$manifest_name.tmp" "$OUT_DIR/$manifest_name"
  echo "Published $apk_name ($version_name, $(du -h "$OUT_DIR/$apk_name" | cut -f1), sha256=${sha:0:12}…) -> $OUT_DIR/$manifest_name"
}

build_arm64_split_entry() {
  local task="$1"
  local src="$2"
  local split_name="$3"
  local version_name="$4"
  ./gradlew "$task" -Pvc="$VC" -Pabi=arm64-v8a --console=plain >&2
  cp "$src" "$OUT_DIR/$split_name.tmp"
  mv "$OUT_DIR/$split_name.tmp" "$OUT_DIR/$split_name"
  local sha
  sha="$(sha256sum "$OUT_DIR/$split_name" | awk '{print $1}')"
  local sig
  sig="$(sign_manifest_entry "$version_name" "$split_name" "$sha")"
  local sig_field=""
  [ -n "$sig" ] && sig_field=",\"sig\":\"$sig\""
  echo "Published $split_name ($(du -h "$OUT_DIR/$split_name" | cut -f1), sha256=${sha:0:12}…)" >&2
  printf '{"arm64-v8a":{"apk":"%s","sha256":"%s"%s}}' "$split_name" "$sha" "$sig_field"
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
  KIOSK_ABIS=""
  if [ "$WITH_ABI_SPLITS" -eq 1 ]; then
    KIOSK_VER="${APP_VERSION}.${VC}"
    cp "app/build/outputs/apk/kiosk/release/app-kiosk-release.apk" "$OUT_DIR/house.apk.tmp"
    mv "$OUT_DIR/house.apk.tmp" "$OUT_DIR/house.apk"
    KIOSK_UNI_SHA="$(sha256sum "$OUT_DIR/house.apk" | awk '{print $1}')"
    KIOSK_UNI_SIG="$(sign_manifest_entry "$KIOSK_VER" "house.apk" "$KIOSK_UNI_SHA")"
    KIOSK_ABIS="$(build_arm64_split_entry ":app:assembleKioskRelease" "app/build/outputs/apk/kiosk/release/app-kiosk-release.apk" "house-arm64-v8a.apk" "$KIOSK_VER")"
    KIOSK_SIG_FIELD=""
    [ -n "$KIOSK_UNI_SIG" ] && KIOSK_SIG_FIELD=",\"sig\":\"$KIOSK_UNI_SIG\""
    printf '{"versionCode":%d,"versionName":"%s","apk":"house.apk","sha256":"%s","at":"%s"%s,"abis":%s}\n' \
      "$VC" "$KIOSK_VER" "$KIOSK_UNI_SHA" "$STAMP" "$KIOSK_SIG_FIELD" "$KIOSK_ABIS" > "$OUT_DIR/version.json.tmp"
    mv "$OUT_DIR/version.json.tmp" "$OUT_DIR/version.json"
  else
    publish_apk "app/build/outputs/apk/kiosk/release/app-kiosk-release.apk" "house.apk" "version.json" "${APP_VERSION}.${VC}"
  fi
  if [ -f "launcher/build/outputs/apk/release/launcher-release.apk" ]; then
    cp "launcher/build/outputs/apk/release/launcher-release.apk" "$OUT_DIR/house-launcher.apk.tmp"
    mv "$OUT_DIR/house-launcher.apk.tmp" "$OUT_DIR/house-launcher.apk"
    echo "Published house-launcher.apk (1.0.$VC, $(du -h "$OUT_DIR/house-launcher.apk" | cut -f1))"
  fi
fi

if [ "$EDITION" = "both" ] || [ "$EDITION" = "phone" ]; then
  archive_mapping "app/build/outputs/mapping/phoneRelease/mapping.txt" "phone"
  if [ "$WITH_ABI_SPLITS" -eq 1 ]; then
    PHONE_VER="${APP_VERSION}.${VC}-phone"
    cp "app/build/outputs/apk/phone/release/app-phone-release.apk" "$OUT_DIR/house-phone.apk.tmp"
    mv "$OUT_DIR/house-phone.apk.tmp" "$OUT_DIR/house-phone.apk"
    PHONE_UNI_SHA="$(sha256sum "$OUT_DIR/house-phone.apk" | awk '{print $1}')"
    PHONE_UNI_SIG="$(sign_manifest_entry "$PHONE_VER" "house-phone.apk" "$PHONE_UNI_SHA")"
    PHONE_ABIS="$(build_arm64_split_entry ":app:assemblePhoneRelease" "app/build/outputs/apk/phone/release/app-phone-release.apk" "house-phone-arm64-v8a.apk" "$PHONE_VER")"
    PHONE_SIG_FIELD=""
    [ -n "$PHONE_UNI_SIG" ] && PHONE_SIG_FIELD=",\"sig\":\"$PHONE_UNI_SIG\""
    printf '{"versionCode":%d,"versionName":"%s","apk":"house-phone.apk","sha256":"%s","at":"%s"%s,"abis":%s}\n' \
      "$VC" "$PHONE_VER" "$PHONE_UNI_SHA" "$STAMP" "$PHONE_SIG_FIELD" "$PHONE_ABIS" > "$OUT_DIR/version-phone.json.tmp"
    mv "$OUT_DIR/version-phone.json.tmp" "$OUT_DIR/version-phone.json"
  else
    publish_apk "app/build/outputs/apk/phone/release/app-phone-release.apk" "house-phone.apk" "version-phone.json" "${APP_VERSION}.${VC}-phone"
  fi
fi

if [ "$EDITION" = "both" ] || [ "$EDITION" = "wear" ]; then
  publish_apk "wear/build/outputs/apk/release/wear-release.apk" "house-wear.apk" "version-wear.json" "${APP_VERSION}.${VC}-wear"
fi

if [ "$EDITION" = "both" ] || [ "$EDITION" = "tv" ]; then
  publish_apk "tv/build/outputs/apk/release/tv-release.apk" "house-tv.apk" "version-tv.json" "${APP_VERSION}.${VC}-tv"
fi
