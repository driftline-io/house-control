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
  (cd "$COMP_SRC" && tar --exclude='__pycache__' --exclude='*.pyc' -cf - .) | (cd "$cfg_dir/custom_components/house_control" && tar -xf -)
  if [ -f "$PKG_SRC" ]; then
    python3 - "$PKG_SRC" "$cfg_dir" "$cfg_dir/packages/house_console_helpers.yaml" <<'PY'
import pathlib, re, sys

pkg_src = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
cfg_dir = pathlib.Path(sys.argv[2])
pkg_dst = pathlib.Path(sys.argv[3])

scan_texts = []
for name in ("configuration.yaml", "scripts.yaml", "automations.yaml", "input_boolean.yaml"):
    p = cfg_dir / name
    if p.is_file():
        scan_texts.append(p.read_text(encoding="utf-8", errors="ignore"))
pkg_dir = cfg_dir / "packages"
if pkg_dir.is_dir():
    for p in sorted(pkg_dir.glob("*.yaml")):
        if p.name != "house_console_helpers.yaml":
            scan_texts.append(p.read_text(encoding="utf-8", errors="ignore"))
existing = "\n".join(scan_texts)

has_broadcast = bool(re.search(r"(?m)^\s*broadcast_message\s*:", existing))
has_dryer_bool = bool(re.search(r"(?m)^\s*clothes_dryer_running\s*:", existing))
has_dryer_auto = bool(re.search(
    r"(?m)^\s*(?:-\s*)?id\s*:\s*['\"]?(?:house_console_dryer_running_state|clothes_dryer_running_state)['\"]?(?:\s|$)",
    existing,
))

omitted = []
sec1, rest = pkg_src.split("# 2. Smart-Plug Clothes Dryer Tracking", 1) if "# 2. Smart-Plug Clothes Dryer Tracking" in pkg_src else (pkg_src, "")
sec2, sec3 = rest.split("# 3. AC Auto-Off Timer Pattern", 1) if "# 3. AC Auto-Off Timer Pattern" in rest else (rest, "")

kept_blocks = []
if not has_broadcast:
    kept_blocks.append(sec1.rstrip())
else:
    omitted.append("script.broadcast_message")

has_sec2_active = False
if sec2:
    # Split sec2 into header + input_boolean block + automation block cleanly
    header_end = sec2.find("\ninput_boolean:")
    auto_start = sec2.find("\nautomation:")
    sec2_head = ("# 2. Smart-Plug Clothes Dryer Tracking" + sec2[:header_end]) if header_end != -1 else ""
    bool_blk = sec2[header_end + 1:auto_start] if (header_end != -1 and auto_start != -1) else ""
    auto_blk = sec2[auto_start + 1:] if auto_start != -1 else ""
    parts = []
    if bool_blk and not has_dryer_bool:
        parts.append(bool_blk.rstrip())
    elif bool_blk:
        omitted.append("input_boolean.clothes_dryer_running")
    if auto_blk and not has_dryer_auto:
        parts.append(auto_blk.rstrip())
    elif auto_blk:
        omitted.append("automation.clothes_dryer_running_state")
    if parts:
        has_sec2_active = True
        banner = "# ==============================================================================\n" + sec2_head.strip()
        kept_blocks.append(banner + "\n" + "\n\n".join(parts))

if not kept_blocks:
    if pkg_dst.exists():
        pkg_dst.unlink()
    print("Packages: omitted house_console_helpers.yaml because all helpers already exist (" + ", ".join(omitted) + ").")
else:
    out_parts = list(kept_blocks)
    if sec3:
        out_parts.append("# ==============================================================================\n# 3. AC Auto-Off Timer Pattern" + sec3.rstrip())
    if omitted:
        note = "# Collision check (House Control install-ha.sh): omitted already-defined keys: " + ", ".join(omitted) + "\n"
        out_text = note + "\n\n".join(out_parts) + "\n"
    else:
        out_text = "\n\n".join(out_parts) + "\n"
    pkg_dst.write_text(out_text, encoding="utf-8")
PY
  fi
  local cfg_yaml="$cfg_dir/configuration.yaml"
  if [ -f "$cfg_yaml" ]; then
    cp "$cfg_yaml" "$cfg_yaml.bak.$ts"
    if ! grep -qE '^\s*packages:' "$cfg_yaml"; then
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
    scp -q "$PKG_SRC" "$SSH_HOST:$REMOTE_DIR/packages/.house_console_helpers.src.yaml"
  fi
  ssh "$SSH_HOST" bash -s -- "$REMOTE_DIR" <<'REMOTE_SH'
set -euo pipefail
cfg_dir="$1"
pkg_src="$cfg_dir/packages/.house_console_helpers.src.yaml"
pkg_dst="$cfg_dir/packages/house_console_helpers.yaml"
if [ -f "$pkg_src" ]; then
  if command -v python3 >/dev/null 2>&1; then
    python3 - "$pkg_src" "$cfg_dir" "$pkg_dst" <<'PY'
import pathlib, re, sys

pkg_src = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
cfg_dir = pathlib.Path(sys.argv[2])
pkg_dst = pathlib.Path(sys.argv[3])

scan_texts = []
for name in ("configuration.yaml", "scripts.yaml", "automations.yaml", "input_boolean.yaml"):
    p = cfg_dir / name
    if p.is_file():
        scan_texts.append(p.read_text(encoding="utf-8", errors="ignore"))
pkg_dir = cfg_dir / "packages"
if pkg_dir.is_dir():
    for p in sorted(pkg_dir.glob("*.yaml")):
        if p.name not in ("house_console_helpers.yaml", ".house_console_helpers.src.yaml"):
            scan_texts.append(p.read_text(encoding="utf-8", errors="ignore"))
existing = "\n".join(scan_texts)

has_broadcast = bool(re.search(r"(?m)^\s*broadcast_message\s*:", existing))
has_dryer_bool = bool(re.search(r"(?m)^\s*clothes_dryer_running\s*:", existing))
has_dryer_auto = bool(re.search(
    r"(?m)^\s*(?:-\s*)?id\s*:\s*['\"]?(?:house_console_dryer_running_state|clothes_dryer_running_state)['\"]?(?:\s|$)",
    existing,
))

omitted = []
sec1, rest = pkg_src.split("# 2. Smart-Plug Clothes Dryer Tracking", 1) if "# 2. Smart-Plug Clothes Dryer Tracking" in pkg_src else (pkg_src, "")
sec2, sec3 = rest.split("# 3. AC Auto-Off Timer Pattern", 1) if "# 3. AC Auto-Off Timer Pattern" in rest else (rest, "")

kept_blocks = []
if not has_broadcast:
    kept_blocks.append(sec1.rstrip())
else:
    omitted.append("script.broadcast_message")

if sec2:
    header_end = sec2.find("\ninput_boolean:")
    auto_start = sec2.find("\nautomation:")
    sec2_head = ("# 2. Smart-Plug Clothes Dryer Tracking" + sec2[:header_end]) if header_end != -1 else ""
    bool_blk = sec2[header_end + 1:auto_start] if (header_end != -1 and auto_start != -1) else ""
    auto_blk = sec2[auto_start + 1:] if auto_start != -1 else ""
    parts = []
    if bool_blk and not has_dryer_bool:
        parts.append(bool_blk.rstrip())
    elif bool_blk:
        omitted.append("input_boolean.clothes_dryer_running")
    if auto_blk and not has_dryer_auto:
        parts.append(auto_blk.rstrip())
    elif auto_blk:
        omitted.append("automation.clothes_dryer_running_state")
    if parts:
        banner = "# ==============================================================================\n" + sec2_head.strip()
        kept_blocks.append(banner + "\n" + "\n\n".join(parts))

if not kept_blocks:
    if pkg_dst.exists():
        pkg_dst.unlink()
    print("Packages: omitted house_console_helpers.yaml because all helpers already exist (" + ", ".join(omitted) + ").")
else:
    out_parts = list(kept_blocks)
    if sec3:
        out_parts.append("# ==============================================================================\n# 3. AC Auto-Off Timer Pattern" + sec3.rstrip())
    out_text = (("# Collision check (House Control install-ha.sh): omitted already-defined keys: " + ", ".join(omitted) + "\n\n") if omitted else "") + "\n\n".join(out_parts) + "\n"
    pkg_dst.write_text(out_text, encoding="utf-8")
PY
  else
    existing_files="$(ls "$cfg_dir"/*.yaml "$cfg_dir/packages/"*.yaml 2>/dev/null | grep -v 'house_console_helpers' || true)"
    if [ -n "$existing_files" ] && grep -qE '^\s*(broadcast_message|clothes_dryer_running)\s*:' $existing_files 2>/dev/null; then
      echo "Packages: skipped house_console_helpers.yaml due to existing helper collision (python3 unavailable on remote host)."
    else
      mv -f "$pkg_src" "$pkg_dst"
    fi
  fi
  rm -f "$pkg_src"
fi
cfg_yaml="$cfg_dir/configuration.yaml"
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
