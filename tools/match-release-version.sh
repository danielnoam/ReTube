#!/usr/bin/env bash
# Gives build.gradle the version of a release, for a test build of a branch that hasn't merged the
# release's version bump: with the older number Android would refuse the APK as a downgrade.
# test-build.yml runs it on the runner's checkout only; nothing is committed.
#
#   bash tools/match-release-version.sh dn-1.19.0-1 [build.gradle]
set -euo pipefail
TAG="${1:?usage: match-release-version.sh dn-<x.y.z>-<N> [build.gradle]}"
FILE="${2:-smarttubetv/build.gradle}"
[[ "$TAG" =~ ^dn-([0-9]+)\.([0-9]+)\.([0-9]+)-[1-9][0-9]?$ ]] || { echo "::error::$TAG is not a dn-<x.y.z>-<N> tag"; exit 1; }
VERSION="${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.${BASH_REMATCH[3]}"
# build.gradle's rule: 1.0.1 -> 10001, 1.19.0 -> 11900.
CODE=$((10#${BASH_REMATCH[1]} * 10000 + 10#${BASH_REMATCH[2]} * 100 + 10#${BASH_REMATCH[3]}))
sed -i -E \
  -e "s/versionCode [0-9]+ \* 100 \+ forkRevision/versionCode $CODE * 100 + forkRevision/" \
  -e "s/(def baseName = forkRevision > 0 \? \")[0-9.]+(-\\$\{forkRevision\}\" : \")[0-9.]+\"/\1$VERSION\2$VERSION\"/" \
  "$FILE"
grep -qF "versionCode $CODE * 100 + forkRevision" "$FILE" && grep -qF "\"$VERSION-\${forkRevision}\" : \"$VERSION\"" "$FILE" \
  || { echo "::error::$FILE's version lines have changed shape: update tools/match-release-version.sh"; exit 1; }
echo "Building as $VERSION ($CODE)"
