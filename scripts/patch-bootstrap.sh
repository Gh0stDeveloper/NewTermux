#!/bin/bash
# Patch a stock Termux bootstrap zip for GhostNex Termux (package
# com.ghostnex.termux) so it can be installed with the new $PREFIX.
#
# The stock bootstrap binaries hardcode "/data/data/com.termux/files/usr"
# (31 chars). The new prefix "/data/data/com.ghostnex.termux/files/usr" is
# 40 chars and cannot be written over the old string in place, so the
# replacement is the app's own data directory with a trailing slash
# ("/data/data/com.ghostnex.termux/", 31 chars). The bootstrap therefore
# installs at the app data directory root and files/usr is a symlink to "..".
# $HOME is patched to "/data/data/com.ghostnex.termux/h" (32 chars, "h"
# symlinks to "files/home"). See scripts/patch-binary.py for the exact
# same-length byte replacement.
#
# This script only patches the zip. It does NOT create the install-time
# symlinks (files/usr, <data>/lib, <data>/h): those are created by
# TermuxInstaller.java at install time.
#
# Usage: ./scripts/patch-bootstrap.sh <arch>
#   (expects bootstrap-<arch>.zip in the current directory, rewrites it in place)
# A pre-patched zip needs no patching on device: the installer's patch pass is
# a no-op on it, so the installer accepts stock and pre-patched zips alike.
set -e

ARCH=$1
if [ -z "$ARCH" ]; then
    echo "Usage: $0 <arch>  (aarch64, arm, i686, x86_64)" >&2
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

mkdir -p extract
unzip -q "bootstrap-${ARCH}.zip" -d extract/
cd extract

echo "1. Patching baked-in prefix/home paths (same-length byte replacement)..."
python3 "$SCRIPT_DIR/patch-binary.py"

echo "2. MOTD update..."
if [ -f etc/motd ]; then
    echo "Welcome to GhostNex Termux!" > etc/motd
fi

echo "3. Repacking ${ARCH}..."
zip -q -r "../bootstrap-${ARCH}.zip" .
cd ..
rm -rf extract
echo "Done! Patched bootstrap-${ARCH}.zip for com.ghostnex.termux."
