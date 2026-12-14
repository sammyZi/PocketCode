#!/bin/sh
# Installs the PocketCode bridge for this user on macOS or Linux and puts `pocketcode` on the PATH.
#
#   scripts/install.sh                     build from this checkout (needs JDK 17+) and install
#   scripts/install.sh pocketcode-*.tar.gz install a build downloaded from the GitHub release
#   scripts/install.sh --uninstall         remove it (pairing keys in ~/.pocketcode stay)
#
# Java is bundled; no root needed. Run it again to update.
set -eu
dest="${POCKETCODE_HOME:-$HOME/.local/share/pocketcode}"
bin="$HOME/.local/bin"
repo="$(cd "$(dirname "$0")/.." && pwd)"

if [ "${1:-}" = "--uninstall" ]; then
  rm -f "$bin/pocketcode"; rm -rf "$dest"
  echo "  PocketCode is uninstalled. Pairing keys stay in ~/.pocketcode; delete that folder to forget all phones."
  exit 0
fi

if pgrep -f "$dest/" >/dev/null 2>&1; then
  echo "  pocketcode is running from $dest. Quit it (tray > Quit, or Ctrl+C) and run this again." >&2; exit 1
fi

work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
if [ -n "${1:-}" ]; then
  tar -xzf "$1" -C "$work"
else
  echo "  Building the bridge (the first build takes a few minutes)..."
  "$repo/gradlew" -p "$repo" :bridge:jpackage --quiet
  cp -R "$repo/bridge/build/jpackage/." "$work/"
fi

rm -rf "$dest"; mkdir -p "$dest" "$bin"
cp -R "$work/." "$dest/"
# macOS builds an app bundle; Linux a folder with bin/.
if [ -d "$dest/pocketcode.app" ]; then
  exe="$dest/pocketcode.app/Contents/MacOS/pocketcode"
  # A build downloaded from the internet is quarantined by macOS; this one came from you.
  xattr -dr com.apple.quarantine "$dest/pocketcode.app" 2>/dev/null || true
else
  exe="$dest/pocketcode/bin/pocketcode"
fi
ln -sf "$exe" "$bin/pocketcode"
echo "  Installed to $dest"
case ":$PATH:" in
  *":$bin:"*) echo "  Already on your PATH" ;;
  *) echo "  Add $bin to your PATH (for example in ~/.zshrc or ~/.bashrc):  export PATH=\"\$HOME/.local/bin:\$PATH\"" ;;
esac
echo
echo "  Go to a project folder and run:  pocketcode"
