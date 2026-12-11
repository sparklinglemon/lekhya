#!/usr/bin/env python3
"""Fails if Lekhya's own code in a built APK could reach the network, or if unexpected code ships in it.

Guarantees, read from the APK's DEX files with dexdump:
  - No class of Lekhya's own (dev.sprklmn.*) references networking (java.net, javax.net, android.net other
    than Uri, socket channels, Bluetooth, NFC, SmsManager), web views or browser tabs, the download manager,
    dynamic code loading (dalvik.system, System.load), process execution (Runtime.exec, ProcessBuilder),
    reflection by class name (Class.forName, ClassLoader.loadClass), Intent.ACTION_VIEW (or Compose's
    UriHandler and URL links, which use it), or Uri.parse.
    A reference anywhere in a class counts: a call, a field, a type, a superclass or a string constant.
  - Every class in the APK sits in a namespace of the expected set: Lekhya's own, AndroidX, Kotlin, kotlinx,
    JetBrains and IntelliJ annotations, JSpecify, the AIDL stubs under android.support, Guava's single
    ListenableFuture interface and the coroutines debug markers. A new library namespace fails.

The library code itself is not checked call by call: AndroidX ships dormant compat helpers for sockets and
connectivity. Without the INTERNET permission (scripts/check-manifest.py) Android blocks them anyway.

Usage: scripts/check-dex.py path/to/app.apk
Needs dexdump from the Android SDK build-tools (found through ANDROID_HOME or ANDROID_SDK_ROOT).
"""
import os
import re
import subprocess
import sys
import tempfile
import zipfile

FIRST_PARTY = "Ldev/sprklmn/"

# What Lekhya's own classes must never reference, as regexes over dexdump's output for the class.
FORBIDDEN = {
    "networking": r"Ljava/net/|Ljavax/net/|Landroid/net/(?!Uri;)|Ljava/nio/channels/\w*Socket|"
                  r"Ljava/nio/channels/\w*Datagram|Lokhttp3/|Lorg/apache/http/|Landroid/bluetooth/|"
                  r"Landroid/nfc/|Landroid/telephony/SmsManager;",
    "web view or browser": r"Landroid/webkit/|Landroidx/webkit/|Landroidx/browser/",
    "download manager": r"Landroid/app/DownloadManager",
    "dynamic code loading": r"Ldalvik/system/|Ljava/lang/System;\.load|Ljava/lang/Runtime;\.load",
    "process execution": r"Ljava/lang/Runtime;\.exec|Ljava/lang/ProcessBuilder;|Ljava/lang/Process;",
    "reflection by class name": r"Ljava/lang/Class;\.forName|Ljava/lang/ClassLoader;\.loadClass",
    # Compose's UriHandler and URL links open a browser with ACTION_VIEW on Lekhya's behalf.
    "ACTION_VIEW": r"Landroid/content/Intent;\.ACTION_VIEW|\"android\.intent\.action\.VIEW\"|"
                   r"Landroidx/compose/ui/platform/\w*UriHandler|Landroidx/compose/ui/text/LinkAnnotation\$Url",
    # androidx.core's String.toUri() is Uri.parse under another name; Intent.parseUri builds an intent from one.
    "Uri.parse": r"Landroid/net/Uri;\.parse:|Landroidx/core/net/UriKt;\.toUri|Landroid/content/Intent;\.parseUri",
}

# Every class must start with one of these.
ALLOWED_NAMESPACES = (
    FIRST_PARTY,
    "Landroidx/",
    "Lkotlin/",
    "Lkotlinx/",
    "Lorg/jetbrains/",
    "Lorg/intellij/",
    "Lorg/jspecify/",
    "Landroid/support/",  # AIDL stubs shipped by androidx.core
    "Lcom/google/common/util/concurrent/ListenableFuture;",  # com.google.guava:listenablefuture, one interface
    "L_COROUTINE/",  # kotlinx-coroutines stack trace markers
)

CLASS_LINE = re.compile(r"^\s*Class descriptor\s*: '(L[^']*;)'")


def dexdump():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    tools = os.path.join(sdk, "build-tools")
    versions = sorted(os.listdir(tools), key=lambda v: [int(p) if p.isdigit() else p for p in re.split(r"[.-]", v)]) \
        if os.path.isdir(tools) else []
    path = os.path.join(tools, versions[-1], "dexdump") if versions else ""
    if not os.access(path, os.X_OK):
        sys.exit("dexdump not found under $ANDROID_HOME/build-tools")
    return path


def namespace(descriptor):
    """The first two package levels, e.g. Lcom/example/, for reporting a class outside the expected set."""
    parts = descriptor[1:].split("/")
    return "/".join(parts[:2]) + "/" if len(parts) > 2 else parts[0]


def main():
    if len(sys.argv) != 2:
        sys.exit(f"usage: {sys.argv[0]} path/to/app.apk")
    apk = sys.argv[1]
    tool = dexdump()
    forbidden = {label: re.compile(pattern) for label, pattern in FORBIDDEN.items()}

    first_party = 0
    classes = 0
    hits = {}  # (class, label) -> first matching line
    unexpected = {}  # namespace -> example class
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(apk) as zf:
        dex_files = sorted(n for n in zf.namelist() if re.fullmatch(r"classes\d*\.dex", n))
        if not dex_files:
            sys.exit(f"{apk} has no classes.dex")
        paths = [zf.extract(name, tmp) for name in dex_files]
        with subprocess.Popen([tool, "-d", *paths], stdout=subprocess.PIPE, text=True, errors="replace") as proc:
            current = None
            for line in proc.stdout:
                match = CLASS_LINE.match(line)
                if match:
                    current = match.group(1)
                    classes += 1
                    if current.startswith(FIRST_PARTY):
                        first_party += 1
                    if not current.startswith(ALLOWED_NAMESPACES):
                        unexpected.setdefault(namespace(current), current)
                    continue
                if current is None or not current.startswith(FIRST_PARTY):
                    continue
                for label, pattern in forbidden.items():
                    if (current, label) not in hits and pattern.search(line):
                        hits[(current, label)] = line.split("|", 1)[-1].strip()
        if proc.returncode != 0:
            sys.exit(f"dexdump failed on {apk}")

    print(f"{len(dex_files)} DEX files, {classes} classes, {first_party} of them Lekhya's own.")
    problems = []
    if first_party == 0:
        problems.append(f"no class under {FIRST_PARTY}: is the package name still dev.sprklmn?")
    for (cls, label), line in sorted(hits.items()):
        problems.append(f"{cls} references {label}: {line}")
    for ns, example in sorted(unexpected.items()):
        problems.append(f"unexpected code namespace {ns} (e.g. {example}); a new library? Review it, then add it "
                        f"to ALLOWED_NAMESPACES in {sys.argv[0]}")
    if problems:
        for problem in problems:
            print(f"::error::{apk}: {problem}", file=sys.stderr)
        sys.exit(1)
    print("Lekhya's own code references no network, web, download, code-loading, process, reflection, "
          "ACTION_VIEW or Uri.parse API, and every class is in an expected namespace.")


if __name__ == "__main__":
    main()
