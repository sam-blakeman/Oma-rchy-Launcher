#!/usr/bin/env bash
# Copies the stock Omarchy themes' colours into app/src/main/assets/themes.
#
# By default, reads /usr/share/omarchy/themes when present, or fetches the latest stock
# themes directly from GitHub (omacom/omarchy + omacom/omarchy-themes-backgrounds).
#
#   scripts/sync-themes.sh [--with-wallpapers] [--from-github | themes-dir]
#
# --with-wallpapers also bundles the wallpapers (resized to cover 2560x1600 as WebP when
# ImageMagick `magick` is installed, or copied as-is otherwise), for offline builds.
set -euo pipefail

WALLPAPERS=0
FROM_GITHUB=0
SRC=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --with-wallpapers) WALLPAPERS=1 ;;
    --from-github) FROM_GITHUB=1 ;;
    -h|--help)
      sed -n '2,10p' "$0"
      exit 0
      ;;
    *) SRC="$1" ;;
  esac
  shift
done

DEST="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/themes"
CPUS="$(nproc 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null || echo 4)"

if [ "$FROM_GITHUB" = 0 ] && [ -z "$SRC" ]; then
  if [ -d /usr/share/omarchy/themes ]; then
    SRC="/usr/share/omarchy/themes"
  else
    FROM_GITHUB=1
  fi
fi

rm -rf "$DEST"
mkdir -p "$DEST"

convert_or_copy_bg() {
  local src_file="$1"
  local out_dir="$2"
  mkdir -p "$out_dir"
  if command -v magick >/dev/null 2>&1; then
    local out="$out_dir/$(basename "${src_file%.*}").webp"
    magick "$src_file" -resize "2560x1600^" -quality 80 "$out"
  else
    cp "$src_file" "$out_dir/$(basename "$src_file")"
  fi
}

if [ "$FROM_GITHUB" = 1 ]; then
  echo "Fetching stock themes from omacom/omarchy on GitHub..."
  THEMES_JSON="$(curl -fsSL -H 'User-Agent: Oma-rchy-Launcher' -H 'Accept: application/vnd.github+json' \
    'https://api.github.com/repos/omacom/omarchy/contents/themes')"
  THEME_NAMES="$(python3 -c '
import json, sys
for entry in json.load(sys.stdin):
    if entry.get("type") == "dir" and entry.get("name"):
        print(entry["name"])
' <<< "$THEMES_JSON")"

  while IFS= read -r name; do
    [ -n "$name" ] || continue
    mkdir -p "$DEST/$name"
    if ! curl -fsSL -H 'User-Agent: Oma-rchy-Launcher' \
      "https://raw.githubusercontent.com/omacom/omarchy/HEAD/themes/$name/colors.toml" \
      -o "$DEST/$name/colors.toml"; then
      rm -rf "$DEST/$name"
    fi
  done <<< "$THEME_NAMES"

  if [ "$WALLPAPERS" = 1 ]; then
    echo "Fetching wallpapers from omacom/omarchy-themes-backgrounds..."
    TMP_BG="$(mktemp -d)"
    trap 'rm -rf "$TMP_BG"' EXIT
    TREE_JSON="$(curl -fsSL -H 'User-Agent: Oma-rchy-Launcher' -H 'Accept: application/vnd.github+json' \
      'https://api.github.com/repos/omacom/omarchy-themes-backgrounds/git/trees/HEAD?recursive=1')"
    BG_PATHS="$(python3 -c '
import json, sys
exts = {"jpg", "jpeg", "png", "webp"}
for entry in json.load(sys.stdin).get("tree", []):
    if entry.get("type") != "blob":
        continue
    path = entry.get("path", "")
    parts = path.split("/")
    if len(parts) == 2 and parts[1].rsplit(".", 1)[-1].lower() in exts:
        print(path)
' <<< "$TREE_JSON")"

    while IFS= read -r rel; do
      [ -n "$rel" ] || continue
      theme="${rel%%/*}"
      file="${rel#*/}"
      [ -d "$DEST/$theme" ] || continue
      mkdir -p "$TMP_BG/$theme"
      encoded="$(python3 -c 'import sys, urllib.parse; print("/".join(urllib.parse.quote(p) for p in sys.argv[1].split("/")))' "$rel")"
      if curl -fsSL -H 'User-Agent: Oma-rchy-Launcher' \
        "https://raw.githubusercontent.com/omacom/omarchy-themes-backgrounds/HEAD/$encoded" \
        -o "$TMP_BG/$theme/$file"; then
        convert_or_copy_bg "$TMP_BG/$theme/$file" "$DEST/$theme/backgrounds"
      fi
    done <<< "$BG_PATHS"
  fi
else
  for dir in "$SRC"/*/; do
    [ -d "$dir" ] || continue
    name="$(basename "$dir")"
    [ -f "$dir/colors.toml" ] || continue
    mkdir -p "$DEST/$name"
    cp "$dir/colors.toml" "$DEST/$name/colors.toml"
    [ -f "$dir/light.mode" ] && touch "$DEST/$name/light.mode"
    [ "$WALLPAPERS" = 1 ] || continue
    [ -d "$dir/backgrounds" ] || continue
    mkdir -p "$DEST/$name/backgrounds"
    find "$dir/backgrounds" -maxdepth 1 -type f \
      \( -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.png' -o -iname '*.webp' \) -print0 |
      sort -z |
      xargs -0 -P "$CPUS" -I{} sh -c '
        if command -v magick >/dev/null 2>&1; then
          out="$1/$(basename "${2%.*}").webp"
          magick "$2" -resize "2560x1600^" -quality 80 "$out"
        else
          cp "$2" "$1/$(basename "$2")"
        fi
      ' _ "$DEST/$name/backgrounds" {}
  done
fi

THEME_COUNT="$(find "$DEST" -mindepth 1 -maxdepth 1 -type d | wc -l | tr -d ' ')"
WALLPAPER_COUNT="$(find "$DEST" -type f \( -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.png' -o -iname '*.webp' \) | wc -l | tr -d ' ')"
SIZE="$(du -sh "$DEST" | cut -f1)"
echo "Themes: $THEME_COUNT, wallpapers: $WALLPAPER_COUNT, size: $SIZE"
