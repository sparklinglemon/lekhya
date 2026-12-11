#!/usr/bin/env bash
# Installs the Android SDK packages the build needs, with the sdkmanager that ships in the SDK at ANDROID_HOME
# (preinstalled on GitHub's runners), so CI runs no third-party setup action before it handles signing keys.
# The packages come from Google's SDK repository, as Android Studio's would.
#
# Versions must match the build: compileSdk 37 in app/build.gradle.kts, and build-tools 36.0.0 is AGP 9.4.1's
# default.
#
# Usage: scripts/install-android-sdk.sh
set -euo pipefail

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
[ -x "$sdkmanager" ] || { echo "sdkmanager not found at $sdkmanager (set ANDROID_HOME)" >&2; exit 1; }

# `yes` stops with SIGPIPE once sdkmanager has read every answer; that is not a failure.
{ yes || true; } | "$sdkmanager" --licenses > /dev/null
"$sdkmanager" --install 'platform-tools' 'platforms;android-37.0' 'build-tools;36.0.0' > /dev/null
"$sdkmanager" --list_installed
