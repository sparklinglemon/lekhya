#!/usr/bin/env python3
"""Fails unless a built APK's manifest asks for exactly what Lekhya needs, and nothing more.

Guarantees, read from the packaged AndroidManifest.xml with aapt2:
  - The permissions are exactly READ_SMS, RECEIVE_SMS, POST_NOTIFICATIONS, INTERNET (for reading bank emails over
    IMAP; scripts/check-dex.py confines its use to the mail package) and the app's own
    DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION (added by androidx.core), declared signature-level. Any other
    permission fails: ACCESS_NETWORK_STATE, SEND_SMS, Bluetooth, nearby Wi-Fi, contacts, and so on.
  - There is no sharedUserId, which would let the app share another app's user id and its permissions.
  - The exported components are exactly the ones below, each guarded by the same permission as now. A new
    exported component, or one whose guard changed, fails.

Usage: scripts/check-manifest.py path/to/app.apk
Needs aapt2 from the Android SDK build-tools (found through ANDROID_HOME or ANDROID_SDK_ROOT). Checks the
release APK; the debug APK also exports androidx's PreviewActivity and would fail.

Changing a permission or an exported component on purpose means changing the lists below in the same pull
request, where the review can see it.
"""
import os
import re
import subprocess
import sys

PACKAGE = "dev.sprklmn.lekhya"

# `aapt2 dump permissions` output, minus its package line.
EXPECTED_PERMISSIONS = {
    "uses-permission: name='android.permission.READ_SMS'",
    "uses-permission: name='android.permission.RECEIVE_SMS'",
    "uses-permission: name='android.permission.POST_NOTIFICATIONS'",
    "uses-permission: name='android.permission.INTERNET'",
    f"permission: {PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    f"uses-permission: name='{PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'",
}

# protectionLevel 0x2 is signature: only apps signed with Lekhya's key can hold it.
EXPECTED_PROTECTION = {f"{PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION": "0x00000002"}

# Exported component -> the permission a caller needs, or None when anyone may call it.
EXPECTED_EXPORTED = {
    ("activity", f"{PACKAGE}.ui.MainActivity"): None,  # the launcher
    ("receiver", f"{PACKAGE}.sms.SmsReceiver"): "android.permission.BROADCAST_SMS",
    ("service", f"{PACKAGE}.notify.SmsNotificationListener"): "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
    ("receiver", "androidx.profileinstaller.ProfileInstallReceiver"): "android.permission.DUMP",
}

COMPONENTS = {"activity", "activity-alias", "receiver", "service", "provider"}
ANDROID_NS = "http://schemas.android.com/apk/res/android:"


def aapt2():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    tools = os.path.join(sdk, "build-tools")
    versions = sorted(os.listdir(tools), key=lambda v: [int(p) if p.isdigit() else p for p in re.split(r"[.-]", v)]) \
        if os.path.isdir(tools) else []
    path = os.path.join(tools, versions[-1], "aapt2") if versions else ""
    if not os.access(path, os.X_OK):
        sys.exit("aapt2 not found under $ANDROID_HOME/build-tools")
    return path


def run(*command):
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit(f"{' '.join(command)} failed:\n{result.stderr}")
    return result.stdout


def parse_xmltree(text):
    """The manifest's elements as (tag, depth, attributes), in document order."""
    elements = []
    for line in text.splitlines():
        element = re.match(r"^( *)E: (\S+)", line)
        if element:
            elements.append((element.group(2), len(element.group(1)), {}))
            continue
        attribute = re.match(r"^ *A: (\S+?)(?:\(0x[0-9a-f]+\))?=(.*)$", line)
        if attribute and elements:
            name = attribute.group(1).removeprefix(ANDROID_NS)
            value = attribute.group(2)
            quoted = re.match(r'^"(.*?)" \(Raw', value)
            elements[-1][2][name] = quoted.group(1) if quoted else value
    return elements


def exported_components(elements):
    """{(kind, name): permission} of every exported component, explicit or implied by an intent filter."""
    exported = {}
    for i, (tag, depth, attrs) in enumerate(elements):
        if tag not in COMPONENTS:
            continue
        children = []
        for child_tag, child_depth, _ in elements[i + 1:]:
            if child_depth <= depth:
                break
            children.append(child_tag)
        flag = attrs.get("exported")
        # Without android:exported, a component with an intent filter was exported before Android 12; count it.
        if flag == "true" or (flag is None and "intent-filter" in children):
            guard = attrs.get("permission")
            if tag == "provider":
                guard = guard or attrs.get("readPermission") or attrs.get("writePermission")
            exported[(tag, attrs.get("name"))] = guard
    return exported


def main():
    if len(sys.argv) != 2:
        sys.exit(f"usage: {sys.argv[0]} path/to/app.apk")
    apk = sys.argv[1]
    tool = aapt2()
    problems = []

    permissions = run(tool, "dump", "permissions", apk)
    print(permissions, end="")
    lines = [line.strip() for line in permissions.splitlines() if line.strip()]
    if f"package: {PACKAGE}" not in lines:
        problems.append(f"package is not {PACKAGE}")
    found = {line for line in lines if not line.startswith("package:")}
    for extra in sorted(found - EXPECTED_PERMISSIONS):
        problems.append(f"unexpected permission: {extra}")
    for missing in sorted(EXPECTED_PERMISSIONS - found):
        problems.append(f"expected permission missing: {missing}")

    tree = run(tool, "dump", "xmltree", "--file", "AndroidManifest.xml", apk)
    elements = parse_xmltree(tree)

    for tag, _, attrs in elements:
        if tag == "manifest" and any(name.startswith("sharedUser") for name in attrs):
            problems.append("the manifest sets sharedUserId")
        if tag == "permission" and attrs.get("name") in EXPECTED_PROTECTION:
            level = attrs.get("protectionLevel")
            if level != EXPECTED_PROTECTION[attrs["name"]]:
                problems.append(f"{attrs['name']} has protectionLevel {level}, expected signature (0x00000002)")

    exported = exported_components(elements)
    print("Exported components:")
    for (kind, name), guard in sorted(exported.items()):
        print(f"  {kind} {name} (permission: {guard or 'none'})")
    for key, guard in sorted(exported.items()):
        if key not in EXPECTED_EXPORTED:
            problems.append(f"new exported {key[0]} {key[1]} (permission: {guard or 'none'})")
        elif EXPECTED_EXPORTED[key] != guard:
            problems.append(f"exported {key[0]} {key[1]} is now guarded by {guard or 'nothing'}, "
                            f"expected {EXPECTED_EXPORTED[key] or 'nothing'}")
    for kind, name in sorted(EXPECTED_EXPORTED.keys() - exported.keys()):
        problems.append(f"{kind} {name} is no longer exported; update EXPECTED_EXPORTED")

    if problems:
        for problem in problems:
            print(f"::error::{apk}: {problem}", file=sys.stderr)
        sys.exit(1)
    print("Permissions and exported components are as expected.")


if __name__ == "__main__":
    main()
