#!/usr/bin/env python3
"""Compares a published Lekhya APK with one rebuilt from the same tag, file by file.

Exits 0 when every file inside the two APKs is byte-for-byte identical, apart from what a rebuild cannot or
need not reproduce: the v1 signature files under META-INF (Lekhya signs with v2, which lives outside the zip
entries) and META-INF/version-control-info.textproto, which records the commit only when the build runs in a
full git checkout. Lists every other file that differs or exists in one APK only, and exits 1.

Usage: scripts/compare-apk.py published.apk rebuilt.apk
"""
import hashlib
import re
import sys
import zipfile

IGNORED = re.compile(r"META-INF/(?:[^/]+\.(?:SF|RSA|DSA|EC)|MANIFEST\.MF|version-control-info\.textproto)")


def digests(path):
    with zipfile.ZipFile(path) as apk:
        return {name: hashlib.sha256(apk.read(name)).hexdigest() for name in apk.namelist() if not name.endswith("/")}


def main():
    if len(sys.argv) != 3:
        sys.exit(f"usage: {sys.argv[0]} published.apk rebuilt.apk")
    published, rebuilt = digests(sys.argv[1]), digests(sys.argv[2])
    differ = []
    for name in sorted(published.keys() | rebuilt.keys()):
        if IGNORED.fullmatch(name):
            continue
        if name not in rebuilt:
            differ.append(f"only in {sys.argv[1]}: {name}")
        elif name not in published:
            differ.append(f"only in {sys.argv[2]}: {name}")
        elif published[name] != rebuilt[name]:
            differ.append(f"differs: {name}")
    compared = len(published.keys() & rebuilt.keys())
    if differ:
        print("\n".join(differ))
        sys.exit(f"{len(differ)} files differ ({compared} compared).")
    print(f"All {compared} files match, apart from the signature and version-control info.")


if __name__ == "__main__":
    main()
