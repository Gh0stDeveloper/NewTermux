"""Patch a stock Termux bootstrap tree for GhostNex Termux (package
com.ghostnex.termux) by same-length byte replacement.

The stock bootstrap binaries hardcode the old prefix
"/data/data/com.termux/files/usr" (31 chars) and home
"/data/data/com.termux/files/home" (32 chars). The new prefix
"/data/data/com.ghostnex.termux/files/usr" is 40 chars, so it cannot be
written over the old string in place. The replacement that fits is the app's
own data directory:

- old $PREFIX (31) -> "/data/data/com.ghostnex.termux/" (31, trailing slash;
  "//" collapses in path resolution, so the bootstrap installs at the app
  data directory root and files/usr is a symlink to "..")
- old $HOME   (32) -> "/data/data/com.ghostnex.termux/h" (32; "h" symlinks to
  "files/home")

Exact length matches are CRITICAL for binary integrity: a replacement of a
different length would shift every offset after it in ELF files.

This is the offline equivalent of the patch pass in
app/src/main/java/com/ghostnex/termux/app/TermuxInstaller.java
(patchBootstrapTree / patchPrefixString), which applies the same replacement
on device. Run from inside the extracted bootstrap directory:

    python3 ../scripts/patch-binary.py
"""

import os
import sys


def patch_file(path, old_str, new_str):
    if len(new_str) != len(old_str):
        print(f"Error: length mismatch ({len(old_str)} vs {len(new_str)}) for {path}")
        return
    with open(path, 'rb') as f:
        data = f.read()
    if old_str.encode() not in data:
        return
    print(f"Binary patching {path}...")
    new_data = data.replace(old_str.encode(), new_str.encode())
    with open(path, 'wb') as f:
        f.write(new_data)


if __name__ == "__main__":
    # Exact length matches are CRITICAL for binary integrity
    # /data/data/com.termux/files/usr  (31)
    # /data/data/com.ghostnex.termux/  (31)
    old_u = "/data/data/com.termux/files/usr"
    new_u = "/data/data/com.ghostnex.termux/"

    # /data/data/com.termux/files/home (32)
    # /data/data/com.ghostnex.termux/h (32)
    old_h = "/data/data/com.termux/files/home"
    new_h = "/data/data/com.ghostnex.termux/h"

    for root, dirs, files in os.walk('.'):
        for name in files:
            p = os.path.join(root, name)
            # Skip symlinks: patch their targets, not the links themselves.
            if os.path.islink(p):
                continue
            patch_file(p, old_u, new_u)
            patch_file(p, old_h, new_h)
