#!/usr/bin/env bash
set -euo pipefail

# Idempotent installer for the optional House Control Home Assistant integration & helper YAML.
# Works with a local Home Assistant /config directory or over SSH (e.g. root@homeassistant.local:/config).
# No HACS required.

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
TARGET="/config"
SKIP_RESTART=0
DRY_RUN=0

usage() {
  cat <<'EOF'
Usage: ./install-ha.sh [--target <path | user@host:/config>] [--skip-restart] [--dry-run] [-h|--help]

Examples:
  ./install-ha.sh --target /config
  ./install-ha.sh --target root@homeassistant.local:/config
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --target) TARGET="${2:?--target requires a path or user@host:/path}"; shift ;;
    --skip-restart) SKIP_RESTART=1 ;;
    --dry-run) DRY_RUN=1 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage; exit 2 ;;
  esac
  shift
done

COMP_SRC="$SCRIPT_DIR/custom_components/house_control"
PKG_SRC="$SCRIPT_DIR/packages/house_console_helpers.yaml"

if [ ! -d "$COMP_SRC" ]; then
  echo "ERROR: Missing $COMP_SRC" >&2
  exit 1
fi

install_into_dir() {
  local cfg_dir="$1"
  local ts
  ts="$(date +%Y%m%d_%H%M%S)"
  mkdir -p "$cfg_dir/custom_components/house_control" "$cfg_dir/packages"
  find "$cfg_dir/custom_components/house_control" -maxdepth 1 -type f -delete 2>/dev/null || true
  cp -R "$COMP_SRC/." "$cfg_dir/custom_components/house_control/"
  if [ -f "$PKG_SRC" ]; then
    cp "$PKG_SRC" "$cfg_dir/packages/house_console_helpers.yaml"
  fi
  local cfg_yaml="$cfg_dir/configuration.yaml"
  if [ -f "$cfg_yaml" ]; then
    cp "$cfg_yaml" "$cfg_yaml.bak.$ts"
    if ! grep -qE 'packages:\s*!include_dir_named\s+packages' "$cfg_yaml"; then
      if grep -qE '^homeassistant:' "$cfg_yaml"; then
        python3 - "$cfg_yaml" <<'PY'
import sys, pathlib
p = pathlib.Path(sys.argv[1])
txt = p.read_text(encoding="utf-8")
lines = txt.splitlines(keepends=True)
out = []
inserted = False
for line in lines:
    out.append(line)
    if not inserted and line.lstrip() == line and line.startswith("homeassistant:"):
        out.append("  packages: !include_dir_named packages\n")
        inserted = True
p.write_text("".join(out), encoding="utf-8")
PY
      else
        printf '\nhomeassistant:\n  packages: !include_dir_named packages\n' >> "$cfg_yaml"
      fi
    fi
  fi
}

if [[ "$TARGET" == *:* ]]; then
  SSH_HOST="${TARGET%%:*}"
  REMOTE_DIR="${TARGET#*:}"
  echo "Installing House Control HA integration to $SSH_HOST:$REMOTE_DIR..."
  if [ "$DRY_RUN" -eq 1 ]; then
    echo "[dry-run] Would copy custom_components/house_control and packages/ to $SSH_HOST:$REMOTE_DIR"
    exit 0
  fi
  ssh "$SSH_HOST" "mkdir -p '$REMOTE_DIR/custom_components/house_control' '$REMOTE_DIR/packages' && find '$REMOTE_DIR/custom_components/house_control' -maxdepth 1 -type f -delete 2>/dev/null || true"
  scp -rq "$COMP_SRC/." "$SSH_HOST:$REMOTE_DIR/custom_components/house_control/"
  if [ -f "$PKG_SRC" ]; then
    scp -q "$PKG_SRC" "$SSH_HOST:$REMOTE_DIR/packages/house_console_helpers.yaml"
  fi
  ssh "$SSH_HOST" bash -s -- "$REMOTE_DIR" <<'REMOTE_SH'
set -euo pipefail
cfg_yaml="$1/configuration.yaml"
if [ -f "$cfg_yaml" ]; then
  cp "$cfg_yaml" "$cfg_yaml.bak.$(date +%Y%m%d_%H%M%S)"
  if ! grep -qE 'packages:\s*!include_dir_named\s+packages' "$cfg_yaml"; then
    if grep -qE '^homeassistant:' "$cfg_yaml"; then
      tmp_yaml="$(mktemp)"
      awk '
        !done && /^homeassistant:/ {
          print
          print "  packages: !include_dir_named packages"
          done = 1
          next
        }
        { print }
      ' "$cfg_yaml" > "$tmp_yaml" && mv "$tmp_yaml" "$cfg_yaml"
    else
      printf '\nhomeassistant:\n  packages: !include_dir_named packages\n' >> "$cfg_yaml"
    fi
  fi
fi
REMOTE_SH
  if [ "$SKIP_RESTART" -eq 0 ]; then
    ssh "$SSH_HOST" "command -v ha >/dev/null 2>&1 && ha core check && ha core restart || true"
  fi
else
  echo "Installing House Control HA integration to $TARGET..."
  if [ "$DRY_RUN" -eq 1 ]; then
    echo "[dry-run] Would copy custom_components/house_control and packages/ to $TARGET"
    exit 0
  fi
  install_into_dir "$TARGET"
fi

echo ""
echo "Done! Next in Home Assistant:"
echo "  Settings -> Devices & Services -> + Add Integration -> House Control"
echo "House Control apps will automatically detect it and hand off Promises, Thermostat Guard, and Care/Baton sync."
