#!/usr/bin/env bash
# Puts the Android jars the unit tests run on into ~/.m2, where Robolectric looks before downloading.
#
# Robolectric fetches these itself while the tests run (~500 MB, one try, Maven Central only), and
# setup-java's Gradle cache doesn't cover them: one "429 Too Many Requests" failed the whole CI run.
# CI.yml caches the folder; this script checks what is there, downloads what is missing (retrying,
# then from Google's mirror of Maven Central) and keeps a jar only if its checksum matches.
#
#   tools/robolectric_jars.sh           verify, and download what is missing
#   tools/robolectric_jars.sh --check   after the tests: warn about jars that aren't in the list
#
# The list goes with robolectricVersion (SharedModules/constants.gradle) and the tests' @Config(sdk).
# When either changes, tests still work (Robolectric downloads the new jar) but --check warns: add
# the jar here with the contents of its .sha512 on Maven Central.
set -euo pipefail

DIR="${ROBOLECTRIC_JARS_DIR:-$HOME/.m2/repository/org/robolectric/android-all-instrumented}"
REPOS="${ROBOLECTRIC_REPOS:-https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2}"

# <version> <sha512>
JARS="
8.1.0-robolectric-4611349-i7 f6b923d67e9165f35592f1baa007f9c25906c2b81b1474ec4e20e2886f5e8bfe2893abaf08b35b8c9d480599620998c65177ef5d0e3b1b5bae89b55dad18e79b
9-robolectric-4913185-2-i7 24687b9ea919eb20f5e27e47274f2aa711e98eb332d4769d34044a3b4952a71393831d0a3f61ba726dc8fe220673a76138c11a0716f304999e5b029146fe88eb
13-robolectric-9030017-i7 0ffcb15c867dcfd87e57b6eef601067de84d23db0e818f8ea8a6035745482a144e91eb65a7f532dd9614ce27eba67204b117b7185058c2aac074dcb26e62acc9
14-robolectric-10818077-i7 7cdc0b1306e7865f1acd25a363073149654caee5b8e278c5ae37ff4724185724eff39f0b0111800b521e640bb28698d9d2e655134a801569a0f07470e7b5f455
"

if [ "${1:-}" = "--check" ]; then
  for jar in "$DIR"/*/*.jar; do
    [ -e "$jar" ] || continue
    version=$(basename "$(dirname "$jar")")
    grep -q "^$version " <<< "$JARS" ||
      echo "::warning::Robolectric downloaded $version, which isn't in tools/robolectric_jars.sh, so CI doesn't cache it"
  done
  exit 0
fi

matches() { [ -f "$1" ] && echo "$2  $1" | sha512sum --check --status; }

fetch() { # <version> <sha512>
  local name="android-all-instrumented-$1.jar" repo
  local jar="$DIR/$1/$name"
  if matches "$jar" "$2"; then echo "$1: already here"; return; fi
  mkdir -p "$DIR/$1"
  rm -f "$jar"
  for repo in $REPOS; do
    # --retry-all-errors covers 429; curl waits as long as Retry-After says, within --retry-max-time.
    if curl --fail --silent --show-error --location --connect-timeout 20 --speed-limit 10000 --speed-time 30 \
        --retry 4 --retry-all-errors --retry-max-time 120 \
        --output "$jar.part" "$repo/org/robolectric/android-all-instrumented/$1/$name"; then
      if matches "$jar.part" "$2"; then
        mv "$jar.part" "$jar"
        echo "$1: downloaded from $repo"
        return
      fi
      echo "::warning::$1 from $repo has the wrong checksum, not used"
    fi
    rm -f "$jar.part"
  done
  echo "::error::Could not get the Robolectric jar $1 from any repository"
  return 1
}

failed=0
while read -r version sha; do
  [ -n "$version" ] || continue
  fetch "$version" "$sha" || failed=1
done <<< "$JARS"
exit $failed
