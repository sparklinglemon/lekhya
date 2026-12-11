#!/usr/bin/env bash
# Fails when the set of libraries packaged into the release APK changes without review.
#
# Guarantees: the modules Gradle resolves for releaseRuntimeClasspath (every library that ends up in the
# release APK, with the version actually picked) equal the committed baseline in
# gradle/release-runtime-dependencies.txt. A new library, a removed one or a version change fails until the
# baseline is updated in the same pull request, where the review sees it.
# (gradle/verification-metadata.xml separately pins the sha256 of every file Gradle downloads.)
#
# Usage: scripts/check-dependencies.sh [--update] [extra gradle arguments...]
#   --update   rewrite the baseline from the current build instead of comparing
set -euo pipefail

cd "$(dirname "$0")/.."
baseline=gradle/release-runtime-dependencies.txt
update=false
if [ "${1:-}" = "--update" ]; then
  update=true
  shift
fi

tree=$(./gradlew -q "$@" :app:dependencies --configuration releaseRuntimeClasspath)
if printf '%s\n' "$tree" | grep -q ' FAILED$'; then
  printf '%s\n' "$tree" | grep ' FAILED$' >&2
  echo "::error::Some release dependencies did not resolve." >&2
  exit 1
fi

# One group:name:version per resolved module. "a:b:1.0 -> 1.2" was resolved to 1.2; "(c)" lines are only
# constraints and "(n)" lines are not resolved, so neither is a module in the APK.
modules=$(printf '%s\n' "$tree" \
  | sed -n 's/^[-+|\\ ]*--- //p' \
  | grep -Ev ' \((c|n)\)$' \
  | sed 's/ (\*)$//' \
  | awk '{
      split($1, coord, ":")
      version = coord[3]
      arrow = index($0, " -> ")
      if (arrow) version = substr($0, arrow + 4)
      print coord[1] ":" coord[2] ":" version
    }' \
  | LC_ALL=C sort -u)

if $update; then
  {
    echo "# Every module in the release APK (releaseRuntimeClasspath), as resolved. Checked by"
    echo "# scripts/check-dependencies.sh; regenerate with scripts/check-dependencies.sh --update."
    printf '%s\n' "$modules"
  } > "$baseline"
  echo "Wrote $(printf '%s\n' "$modules" | wc -l) modules to $baseline."
  exit 0
fi

if ! diff -u --label "$baseline" --label "this build" <(grep -v '^#' "$baseline") <(printf '%s\n' "$modules"); then
  echo "::error::The release dependencies differ from $baseline (- baseline, + this build). If the change is" \
    "intended, run scripts/check-dependencies.sh --update and commit the result." >&2
  exit 1
fi
echo "Release dependencies match $baseline ($(printf '%s\n' "$modules" | wc -l) modules)."
