# Test builds

Try a pull request on the phone before it is released. Copied from Waypage's test builds.

## Using it
1. Open a pull request and add the label **`test`** (or **`test-android`**; ReTube has no iOS app, so they
   are the same), or put "manual testing" in the PR title.
2. About 10-15 minutes later the pre-release `test-<branch>` appears on the Releases page, with the
   signed APKs. Every push to the branch remakes it.
3. On the phone: **Settings > About > Test builds**, tap the build (its progress shows in orange), tap
   again to install. It installs over
   ReTube and keeps your data and sign-in.
   The X beside it cancels the download. It carries on when you leave the app, with a notification that has
   its own Cancel, and says when the build is ready to install.
   The arrow at the right pulls up the build's version, what to test in it and its download. Tick each
   expected result once you have seen it: the ticks stay on the phone, for that build only.
4. **Back to the release**, on the same screen, installs the latest `dn-*` release again.
5. Removing the label, closing the PR or deleting the branch deletes the pre-release and its tag.

## How it works
- `.github/workflows/test-builds.yml` watches labels and starts `test-build.yml` on the branch (and
  removes the pre-release). `test-build.yml` gates on the label or title, builds `assembleStmobileRelease`
  with the fork key, then `tools/test-build.sh create` publishes the pre-release.
- Same versionCode as the latest release: the build passes `-PforkRevision=N` of the latest `dn-*`
  release (versionCode = `<base> * 100 + N`, the base being build.gradle's, e.g. 11800 for 1.18.0), so it installs over that release and the release installs
  back over it. Its versionName is `<x.y.z>-<N>-test.<sha7>`.
- `-PtestBranch/-PtestCommit/-PtestPr` become `BuildConfig.TEST_BRANCH/COMMIT/PR`. A test build says so in
  About and doesn't check for updates by itself.
- The pre-release is never GitHub's "latest", so `releases/latest/download/newtube.json` (the updater)
  never offers it. Pages, Discord, VirusTotal and the update feed skip pre-releases.
- The notes begin with `version:`, `code:`, `branch:`, `commit:`, `pr:`; the app reads them
  (`update/TestBuilds.java`).

- What to test comes from the pull request's description on GitHub, read when the arrow is tapped
  (`update/TestNotes.java`), so editing the description is enough, with no new build. It takes the
  "What to test" section, else the steps after "To try:", else the "Not tested" section, else it shows
  the opening and says that nothing is listed.
- `update/TestBuildDownloadService.java` is the foreground service that keeps the download going in the
  background, as `UpdateDownloadService` does for a release.

## Rules
- **Give the pull request a `## What to test` section**: short numbered steps for the phone, in plain words.
  Each step has what to do as bullets and what should happen as `- [ ]`, which the app shows as a checkbox:

  ```
  ## What to test
  Install this build first.

  1. **Cancel a download**
     - Tap a build to download it
     - Tap the X
     - [ ] It stops, and tapping the build starts it again
  ```

  What stands before step 1 goes in a box at the top. A section in any other shape (text after the steps,
  headings inside it, no `- [ ]`) is shown as plain text.
- **Don't change the base version in `smarttubetv/build.gradle` on a feature branch.** A raised version
  can't go back to the release without an uninstall (the page warns). The release PR does the bump.
- Needs the `SIGNING_KEY`, `KEY_STORE_PASSWORD`, `ALIAS`, `KEY_PASSWORD` secrets (as `fork-release.yml`);
  without them nothing is built, since an unsigned APK can't install over ReTube.
- Create the `test` and `test-android` labels once in the repository.
- Before this system is merged to `main`, GitHub can't start `test-build.yml` by name, so adding the label
  alone builds nothing: push to the labelled branch instead (that run's gate sees the label). After the
  merge the label works on its own.
