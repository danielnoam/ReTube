#!/usr/bin/env bash
# Starts "Test build" (test-build.yml) for every open pull request that has a test build.
# fork-release.yml runs it after publishing a release: the new release has a higher versionCode,
# so Android would refuse the test builds made before it.
#
#   bash tools/rebuild-test-builds.sh            # start the builds
#   bash tools/rebuild-test-builds.sh --dry-run  # only list them
#
# Same rule as test-build.yml's gate: the label test or test-android, or "manual testing" in the
# title. Pull requests from forks never get a test build. Needs GH_TOKEN and GITHUB_REPOSITORY.
set -euo pipefail
REPO="${GITHUB_REPOSITORY:?}"
# Titles are only matched, never printed or run.
LIST="$(gh api --paginate "repos/$REPO/pulls?state=open&per_page=100" --jq '.[]
  | select((.head.repo.full_name // "" | ascii_downcase) == (.base.repo.full_name | ascii_downcase))
  | select(any(.labels[].name; . == "test" or . == "test-android") or (.title | ascii_downcase | contains("manual testing")))
  | "\(.number)\t\(.head.ref)"')"
[ -n "$LIST" ] || { echo "No open pull request has a test build"; exit 0; }

failed=0
while IFS=$'\t' read -r number branch; do
  if [ "${1:-}" = --dry-run ]; then echo "would rebuild #$number ($branch)"; continue; fi
  if gh workflow run test-build.yml --ref "$branch" -R "$REPO" < /dev/null; then
    echo "rebuilding #$number ($branch)"
  else
    echo "::warning::Couldn't start the test build of #$number ($branch): run \"Test build\" on it by hand"
    failed=1
  fi
done <<< "$LIST"
exit $failed
