---
name: check-upstream
description: Sweep ReTube's upstreams (aleixrodriala, yuliskov) and our own repos for new commits, issues and PRs, then report what's worth porting. Use when Daniel says "check upstream".
---

# Check upstream

"Check upstream" means a **read-only sweep**: no merges, cherry-picks, branches or PRs unless Daniel
asks afterwards. Report only what's new since the last check, and recommend what to port. Daniel
prefers bug fixes over features.

## Repos

| Repo | Branch | Role |
|---|---|---|
| aleixrodriala/newtube | main | Our upstream (NewTube). Last synced at 1.17.1 = `6f96a1b` |
| aleixrodriala/MediaServiceCore | master | Upstream of our MSC fork |
| yuliskov/MediaServiceCore | master | SmartTube's core, upstream of Aleix's MSC |
| aleixrodriala/SharedModules | master | Upstream of our SharedModules fork |
| yuliskov/SharedModules | master | Upstream of Aleix's SharedModules |
| danielnoam/ReTube | main | Ours (the `danielnoam/newtube` path redirects) |
| danielnoam/MediaServiceCore | master | Ours, the `MediaServiceCore` submodule |
| danielnoam/SharedModules | master | Ours, the `SharedModules` submodule (since 2026-12-07) |

## Baselines

The last-seen SHAs, highest PR/issue numbers and findings are in **project memory**,
`/channel_private/upstream-prs.md` (newest dated entry). Read it first and only report what's newer.
If memory isn't available, use the submodule pointers (`git ls-tree origin/main MediaServiceCore SharedModules`)
and treat anything since the latest `dn-*` tag's date as new.

## 1. Branch heads and PR numbers (works without API access)

```bash
for r in aleixrodriala/newtube aleixrodriala/MediaServiceCore aleixrodriala/SharedModules \
         yuliskov/MediaServiceCore yuliskov/SharedModules; do
  echo "== $r"
  git ls-remote https://github.com/$r.git HEAD
  git ls-remote https://github.com/$r.git 'refs/pull/*/head' | awk -F/ '{print $3}' | sort -n | tail -3 | tr '\n' ' '; echo
done
```

If a head equals the baseline, that repo has no new commits: skip step 2 for it.

## 2. New commits

Clone in a scratch dir. Use partial clones (`--filter=blob:none`). Shallow clones break merge-base
work, so don't use `--depth` when you need to compare forks.

```bash
mkdir -p "$SCRATCH/up" && cd "$SCRATCH/up"
git clone -q --bare --filter=blob:none https://github.com/yuliskov/MediaServiceCore.git yMSC
git -C yMSC log --date=short --format='%h %ad %s' --since=<last check date>
git -C yMSC show --stat --format='%s%n%b' <sha>      # size + intent of each commit
```

What does the fork lack? Fetch upstream into the fork's clone and diff the ranges:

```bash
git clone -q --bare --filter=blob:none https://github.com/danielnoam/SharedModules.git aSM
git -C aSM fetch -q https://github.com/yuliskov/SharedModules.git master:refs/y/master
git -C aSM log --date=short --format='%h %ad %s' --no-merges --since=<date> master..refs/y/master
```

Before calling a commit "missing", check the fork log (`refs/y/master..master`) for the same fix
under another name, and for an `(cherry picked from commit ...)` line. For example, Aleix's `2521380` already reverts the Rx pool the same way
yuliskov's `5b6b5d1` does.

To test whether a candidate applies, use a normal (non-bare) clone:

```bash
git clone -q https://github.com/danielnoam/SharedModules.git w && cd w
git config core.autocrlf false        # upstream build files are CRLF
git fetch -q https://github.com/yuliskov/SharedModules.git master:refs/y/master
git checkout -q -b t
for c in <shas>; do
  git -c user.name=t -c user.email=t@t cherry-pick -x $c >/dev/null 2>&1 && echo "$c clean" \
    || { echo "$c CONFLICT"; git status --short | head; git cherry-pick --abort; }
done
```

For both submodules, compare against **our** forks (the SharedModules example above already does), not
Aleix's. For MediaServiceCore that is `https://github.com/danielnoam/mediaservicecore.git`. Check whether
the touched files even exist there (`git ls-tree -r --name-only master | grep ...`).
Our fork has its own nsig warm-up (`MemoWarmup`, `V8Lane`), its own `PoTokenGate` layout, and the phone's
`/player` order comes from `PhoneSourcePlanner`. So upstream PoToken, solver and client-order commits are
usually N/A, and TV-only items (Lounge/casting, SABR live, TV tiles) are too.

## 3. Issues and PRs

`gh api repos/<other-owner>/...` is refused (403) for repos outside the session's scope, but the
**search API works for any public repo**. Each query needs `is:issue` or `is:pull-request`:

```bash
for t in is:issue is:pull-request; do
  for r in aleixrodriala/newtube aleixrodriala/MediaServiceCore aleixrodriala/SharedModules \
           yuliskov/MediaServiceCore yuliskov/SharedModules danielnoam/ReTube danielnoam/MediaServiceCore danielnoam/SharedModules; do
    echo "== $r $t"
    gh api -X GET search/issues -f q="repo:$r $t updated:>=<last check date>" -f per_page=50 \
      --jq '.items[] | "\(.number) cr=\(.created_at[:10]) upd=\(.updated_at[:10]) \(.state) c=\(.comments) \(.title)"'
  done
done
```

Read a body through search too (`--jq '.items[] | select(.number==N) | .body'`). Comment threads
aren't in search results. If you need them, use a web-fetch agent on the github.com issue page.
`user-attachments` (logs, videos) can't be downloaded from the cloud.

To read an upstream PR's code: `git fetch https://github.com/<repo>.git refs/pull/N/head:pr-N`,
then test-merge it onto ReTube `origin/main` the same way as the cherry-picks above.

For each new upstream **bug** report, say whether ReTube likely has the bug (read our code), and
mark it unverified unless you reproduced it.

## 4. Report

Post one reply. Lead with the outcome ("nothing new" or "N things worth porting"), then one short
section per area:

1. **aleixrodriala/newtube**: commits, new issues (bugs first), new PRs.
2. **MediaServiceCore upstreams**: new commits or PRs, each with a port / skip / N/A verdict and a short reason.
3. **SharedModules upstreams**: same, compared against our fork (danielnoam/SharedModules).
4. **Our repos**: open issues and PRs, plus any that changed.

End with a short recommendation: what to port (bug fixes first) and how big each port is.

## 5. Save

Add a dated entry to `/channel_private/upstream-prs.md` in project memory with the new heads,
the highest PR/issue numbers seen, and each verdict, so the next check starts from there.
