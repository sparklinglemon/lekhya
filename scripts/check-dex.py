#!/usr/bin/env python3
"""Fails if Lekhya's own code could reach the network outside its mail reader, or if unexpected code ships.

Two checks, read from an APK's DEX files with dexdump. Each takes its own APK:

  --code DEBUG_APK      Only classes in the mail package (dev.sprklmn.lekhya.mail) may open a connection: a TLS
                        socket to the IMAP server the user set up. Even there, HTTP and URL clients, plain, server
                        or datagram sockets, trust or key overrides and android.net are forbidden.
                        No other class of Lekhya's own (dev.sprklmn.*) references networking (java.net, javax.net,
                        android.net other than Uri, socket channels, Bluetooth, NFC, SmsManager), web views or
                        browser tabs, the download manager, dynamic code loading (dalvik.system, System.load),
                        process execution (Runtime.exec, ProcessBuilder), reflection by class name (Class.forName,
                        ClassLoader.loadClass), Intent.ACTION_VIEW (or Compose's UriHandler and URL links, which
                        use it), or Uri.parse. A reference anywhere in a class counts: a call, a field, a type, a
                        superclass or a string constant.
                        This reads the debug APK: the same source, compiled without R8. The release build's R8
                        inlines and merges library code into Lekhya's classes, so there a library's dormant
                        socket helper would look like Lekhya's own code.

  --classes RELEASE_APK Every class in the shipped APK sits in a namespace of the expected set: Lekhya's own,
                        AndroidX, Kotlin, kotlinx, JetBrains and IntelliJ annotations, JSpecify, the AIDL stubs
                        under android.support, Guava's single ListenableFuture interface and the coroutines debug
                        markers. A new library namespace fails. R8's placeholders for platform classes newer than
                        a phone (synthetic, under android.*, nothing but a static initializer that throws
                        NoClassDefFoundError) are allowed by that shape, never by name.

The library code itself is not checked call by call: AndroidX ships dormant compat helpers for sockets and
connectivity, and nothing of Lekhya's calls them. The namespace check keeps out any library that brings its own
network client, and scripts/check-manifest.py keeps INTERNET the only network permission.

Usage: scripts/check-dex.py --code path/to/app-debug.apk
       scripts/check-dex.py --classes path/to/app-release.apk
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

# The mail reader: the only first-party code that may open a connection, and only a TLS client socket.
MAIL_PACKAGE = FIRST_PARTY + "lekhya/mail/"

# Rules for the mail reader in place of "networking" above. It speaks IMAP over a TLS socket and nothing else, and
# it may not replace the system's certificate checks.
MAIL_FORBIDDEN = {
    "HTTP or URL client": r"Ljava/net/(URL|URI|URLConnection|HttpURLConnection|HttpCookie|CookieHandler|"
                          r"ProxySelector|Authenticator);|Ljava/net/http/|Lokhttp3/|Lorg/apache/http/|"
                          r"Ljavax/net/ssl/HttpsURLConnection;\.(?!getDefaultHostnameVerifier:)",
    "server or datagram socket": r"Ljava/net/(ServerSocket|DatagramSocket|DatagramPacket|MulticastSocket);|"
                                 r"Ljavax/net/ServerSocketFactory;|Ljavax/net/ssl/SSLServerSocket|"
                                 r"Ljava/nio/channels/",
    "plain socket": r"Ljavax/net/SocketFactory;\.getDefault|Ljava/net/Socket;\.<init>|Ljava/net/Proxy;",
    "trust or key override": r"Ljavax/net/ssl/(TrustManager|X509TrustManager|X509ExtendedTrustManager|"
                             r"KeyManager|SSLContext);",
    "android.net": r"Landroid/net/",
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


def platform_placeholder(descriptor, lines):
    """Whether a class is R8's stand-in for a platform class the phone may lack: synthetic, under android.*, with no
    field, no interface but other platform ones, and nothing but a static initializer that throws
    NoClassDefFoundError."""
    text = "".join(lines)
    flags = re.search(r"^\s*Access flags\s*: 0x([0-9a-f]+)", text, re.M)
    head, _, methods = text.partition("Direct methods")
    interfaces, _, fields = head.partition("Static fields")
    return (
        descriptor.startswith("Landroid/")
        and flags is not None and int(flags.group(1), 16) & 0x1000 != 0  # ACC_SYNTHETIC
        and "Superclass        : 'Ljava/lang/Object;'" in text
        and all(name.startswith("Landroid/") for name in re.findall(r"^\s*#\d+\s*: '([^']*)'", interfaces, re.M))
        and re.search(r"^\s*#\d+\s*:", fields, re.M) is None
        and re.findall(r"^\s*name\s*: '([^']*)'", methods, re.M) == ["<clinit>"]
        and re.findall(r"invoke-\S+ \{[^}]*\}, (\S+)", text) == ["Ljava/lang/NoClassDefFoundError;.<init>:()V"]
    )


def classes(apk):
    """Each class in [apk] as its descriptor and its dexdump lines."""
    tool = dexdump()
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(apk) as zf:
        dex_files = sorted(n for n in zf.namelist() if re.fullmatch(r"classes\d*\.dex", n))
        if not dex_files:
            sys.exit(f"{apk} has no classes.dex")
        paths = [zf.extract(name, tmp) for name in dex_files]
        with subprocess.Popen([tool, "-d", *paths], stdout=subprocess.PIPE, text=True, errors="replace") as proc:
            current, lines = None, []
            for line in proc.stdout:
                match = CLASS_LINE.match(line)
                if match:
                    if current:
                        yield current, lines
                    current, lines = match.group(1), []
                elif current:
                    lines.append(line)
            if current:
                yield current, lines
        if proc.returncode != 0:
            sys.exit(f"dexdump failed on {apk}")


def check_code(apk):
    forbidden = {label: re.compile(pattern) for label, pattern in FORBIDDEN.items()}
    mail_rules = {label: re.compile(pattern) for label, pattern in MAIL_FORBIDDEN.items()}
    mail_rules.update({label: pattern for label, pattern in forbidden.items() if label != "networking"})
    first_party = mail = 0
    problems = []
    for descriptor, lines in classes(apk):
        if not descriptor.startswith(FIRST_PARTY):
            continue
        first_party += 1
        in_mail = descriptor.startswith(MAIL_PACKAGE)
        mail += in_mail
        for label, pattern in (mail_rules if in_mail else forbidden).items():
            line = next((line for line in lines if pattern.search(line)), None)
            if line is not None:
                problems.append(f"{descriptor} references {label}: {line.split('|', 1)[-1].strip()}")
    if first_party == 0:
        problems.append(f"no class under {FIRST_PARTY}: is the package name still dev.sprklmn?")
    print(f"{first_party} of Lekhya's own classes read, {mail} of them in the mail reader.")
    return problems, ("Outside the mail reader, Lekhya's own code references no network API; the mail reader uses no "
                      "HTTP, URL, plain, server or datagram socket or trust override; and no class references a web, "
                      "download, code-loading, process, reflection, ACTION_VIEW or Uri.parse API.")


def check_classes(apk):
    count = first_party = placeholders = 0
    unexpected = {}  # namespace -> example class
    for descriptor, lines in classes(apk):
        count += 1
        if descriptor.startswith(FIRST_PARTY):
            first_party += 1
        if descriptor.startswith(ALLOWED_NAMESPACES):
            continue
        if platform_placeholder(descriptor, lines):
            placeholders += 1
        else:
            unexpected.setdefault(namespace(descriptor), descriptor)
    problems = [f"unexpected code namespace {ns} (e.g. {example}); a new library? Review it, then add it to "
                f"ALLOWED_NAMESPACES in {sys.argv[0]}" for ns, example in sorted(unexpected.items())]
    if first_party == 0:
        problems.append(f"no class under {FIRST_PARTY}: is the package name still dev.sprklmn?")
    print(f"{count} classes, {first_party} of them Lekhya's own, {placeholders} R8 platform placeholders.")
    return problems, "Every class is in an expected namespace."


def main():
    checks = {"--code": check_code, "--classes": check_classes}
    if len(sys.argv) != 3 or sys.argv[1] not in checks:
        sys.exit(f"usage: {sys.argv[0]} --code path/to/app-debug.apk | --classes path/to/app-release.apk")
    apk = sys.argv[2]
    problems, success = checks[sys.argv[1]](apk)
    if problems:
        for problem in problems:
            print(f"::error::{apk}: {problem}", file=sys.stderr)
        sys.exit(1)
    print(success)


if __name__ == "__main__":
    main()
