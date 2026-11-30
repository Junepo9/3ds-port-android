#!/usr/bin/env bash
# Fetch the pinned native core (the Azahar fork) into core/azahar/.
#
#   bash tools/vendor-azahar.sh                    # source only (~50 MB, enough to read code)
#   bash tools/vendor-azahar.sh --with-submodules  # full source tree (~1.5 GB, needed to build)
#
# core/azahar/ is git-ignored: it is a checkout of another repository, not a copy of it.
# CI does not use this script; it checks out the same pin directly.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
pin="$root/core/AZAHAR_PIN"
dest="$root/core/azahar"

with_submodules=0
for arg in "$@"; do
    case "$arg" in
        --with-submodules) with_submodules=1 ;;
        *) echo "unknown argument: $arg" >&2; exit 2 ;;
    esac
done

repo="$(sed -n 's/^repo=//p' "$pin")"
commit="$(sed -n 's/^commit=//p' "$pin")"
[ -n "$repo" ] && [ -n "$commit" ] || { echo "core/AZAHAR_PIN is missing repo= or commit=" >&2; exit 1; }

echo "native core: $repo @ $commit"

if [ -d "$dest/.git" ] && [ "$(git -C "$dest" rev-parse HEAD 2>/dev/null || true)" = "$commit" ]; then
    echo "already at that commit: $dest"
else
    rm -rf "$dest"
    mkdir -p "$dest"
    git -C "$dest" init -q
    git -C "$dest" remote add origin "https://github.com/$repo.git"
    git -C "$dest" fetch -q --depth 1 origin "$commit"
    git -C "$dest" checkout -q FETCH_HEAD
fi

if [ "$with_submodules" = 1 ]; then
    echo "fetching submodules (this is the large step)…"
    git -C "$dest" submodule update --init --recursive --depth 1
fi

echo "checked out $dest"
echo "license: $(sed -n 's/^license=//p' "$pin") — see $dest/LICENSE.txt"
echo
echo "to build the native APK locally you need JDK 17, the Android SDK, NDK 27.3.13750724 and"
echo "CMake 3.30.3, then:"
echo "  cd $dest/src/android && ./gradlew assembleVanillaRelease"
