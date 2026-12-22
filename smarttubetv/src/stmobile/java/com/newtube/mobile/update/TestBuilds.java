package com.newtube.mobile.update;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.FileHelpers;
import com.liskovsoft.smartyoutubetv2.tv.BuildConfig;
import com.liskovsoft.smartyoutubetv2.tv.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Test builds (docs/releases/TEST-BUILDS.md): the pre-releases {@code test-<branch>} that
 * .github/workflows/test-build.yml publishes for a labelled pull request. Settings > About > Test
 * builds lists them, downloads one and hands it to Android's installer, exactly as the update sheet
 * does for a release. A test build has the same versionCode as the latest {@code dn-*} release, so it
 * installs over it and the release installs back over it ("Back to the release").
 *
 * <p>Main thread only. The list and each download have a thread of their own, so the list can refresh
 * while a build downloads.</p>
 */
public final class TestBuilds {
    private static final String TAG = "TestBuilds";
    private static final String API = "https://api.github.com/repos/danielnoam/ReTube/releases?per_page=60";
    private static final String PULLS = "https://api.github.com/repos/danielnoam/ReTube/pulls/";
    private static final String DIR = "test-builds";
    private static final String APK = "build.apk";

    public enum Load { IDLE, LOADING, READY, FAILED }
    public enum Dl { NONE, DOWNLOADING, READY, FAILED }

    /** One pre-release, as its notes' first lines describe it. */
    public static final class Build {
        public final String tag, title, branch, commit, pr, versionName;
        public final int versionCode;
        @Nullable public final String apkUrl;
        public final long apkSize;
        /** When the APK was built (its upload time, ms since the epoch); 0 when GitHub gave none. */
        public final long createdAt;

        Build(String tag, String title, String branch, String commit, String pr, String versionName,
              int versionCode, @Nullable String apkUrl, long apkSize, long createdAt) {
            this.tag = tag;
            this.title = title;
            this.branch = branch;
            this.commit = commit;
            this.pr = pr;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.apkUrl = apkUrl;
            this.apkSize = apkSize;
            this.createdAt = createdAt;
        }

        public String shortCommit() {
            return commit.length() > 7 ? commit.substring(0, 7) : commit;
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    private static final Map<String, TestNotes> NOTES = new HashMap<>();

    private static Load sLoad = Load.IDLE;
    private static List<Build> sBuilds = new ArrayList<>();
    @Nullable private static Build sStable;
    private static Dl sDl = Dl.NONE;
    @Nullable private static Job sJob;
    @Nullable private static String sDlTag;
    private static String sDlCommit = "";
    private static String sDlTitle = "";
    private static long sBytes;
    private static long sTotal;
    @Nullable private static File sFile;
    /** The Test builds page while it is on screen. */
    @Nullable private static Runnable sListener;
    /** The notification, while a download runs. */
    @Nullable private static Runnable sServiceListener;

    private TestBuilds() {
    }

    /** True when this APK was built by test-build.yml (it carries the branch it came from). */
    public static boolean isTestBuild() {
        return !BuildConfig.TEST_BRANCH.isEmpty();
    }

    public static String installedBranch() {
        return BuildConfig.TEST_BRANCH;
    }

    public static String installedCommit() {
        String c = BuildConfig.TEST_COMMIT;
        return c.length() > 7 ? c.substring(0, 7) : c;
    }

    // ---------------------------------------------------------------------------------
    // State
    // ---------------------------------------------------------------------------------

    public static Load loadState() { return sLoad; }
    public static List<Build> builds() { return sBuilds; }
    @Nullable public static Build stable() { return sStable; }
    public static Dl dlState() { return sDl; }
    public static String dlTitle() { return sDlTitle; }
    public static long dlBytes() { return sBytes; }
    public static long dlTotal() { return sTotal; }

    /** How far a download is, 0-100; 0 when the size isn't known. Pure: tested without Android. */
    public static int percent(long bytes, long total) {
        if (total <= 0 || bytes <= 0) {
            return 0;
        }
        return (int) Math.min(100, bytes * 100 / total);
    }

    /** "Downloading… 42%", or the MB so far when the size isn't known. */
    public static String downloadingText(Context context) {
        return sTotal > 0 ? context.getString(R.string.mobile_settings_test_build_downloading_pct, percent(sBytes, sTotal))
                : context.getString(R.string.mobile_settings_test_build_downloading, sBytes / (1024 * 1024));
    }

    /** The Test builds page asks to be rebuilt when something here changes (null to stop). */
    public static void setListener(@Nullable Runnable listener) {
        sListener = listener;
    }

    static void setServiceListener(@Nullable Runnable listener) {
        sServiceListener = listener;
    }

    private static void changed() {
        if (sServiceListener != null) {
            sServiceListener.run();
        }
        if (sListener != null) {
            sListener.run();
        }
    }

    // ---------------------------------------------------------------------------------
    // List
    // ---------------------------------------------------------------------------------

    public static void load() {
        if (sLoad == Load.LOADING) {
            return;
        }
        sLoad = Load.LOADING;
        changed();
        WORKER.execute(() -> {
            List<Build> builds = null;
            Build stable = null;
            try {
                String json = httpString(API);
                builds = parseBuilds(json, supportedAbis());
                stable = parseStable(json, supportedAbis());
            } catch (Exception e) {
                Log.e(TAG, "listing test builds failed: " + e);
            }
            List<Build> result = builds;
            Build newest = stable;
            MAIN.post(() -> {
                if (result == null) {
                    sLoad = Load.FAILED;
                } else {
                    sBuilds = result;
                    sStable = newest;
                    sLoad = Load.READY;
                }
                changed();
            });
        });
    }

    private static String[] supportedAbis() {
        return android.os.Build.SUPPORTED_ABIS;
    }

    /** The pre-releases tagged test-*, newest first as GitHub lists them. Pure: tested without Android. */
    static List<Build> parseBuilds(String json, String[] abis) throws Exception {
        List<Build> out = new ArrayList<>();
        JSONArray all = new JSONArray(json);
        for (int i = 0; i < all.length(); i++) {
            JSONObject r = all.getJSONObject(i);
            String tag = r.optString("tag_name");
            if (!r.optBoolean("prerelease") || r.optBoolean("draft") || !tag.startsWith("test-")) {
                continue;
            }
            String[] notes = noteFields(r.optString("body"));
            JSONObject asset = pickAsset(r.optJSONArray("assets"), abis);
            String title = r.optString("name").replaceFirst("^Test: ", "");
            out.add(new Build(tag, title.isEmpty() ? tag : title, notes[2].isEmpty() ? tag.substring(5) : notes[2],
                    notes[3], notes[4], notes[0], parseInt(notes[1]),
                    asset != null ? asset.optString("browser_download_url") : null,
                    asset != null ? asset.optLong("size") : 0, builtAt(asset, r)));
        }
        return out;
    }

    /** The newest published dn-* release, for "Back to the release". */
    static Build parseStable(String json, String[] abis) throws Exception {
        JSONArray all = new JSONArray(json);
        for (int i = 0; i < all.length(); i++) {
            JSONObject r = all.getJSONObject(i);
            String tag = r.optString("tag_name");
            if (r.optBoolean("prerelease") || r.optBoolean("draft") || !tag.matches("dn-\\d+\\.\\d+\\.\\d+-\\d+")) {
                continue;
            }
            JSONObject asset = pickAsset(r.optJSONArray("assets"), abis);
            // <x.y.z as xxyyzz> * 100 + N, as build.gradle: the code a test build of this release carries.
            int n = parseInt(tag.substring(tag.lastIndexOf('-') + 1));
            String base = tag.substring(3, tag.lastIndexOf('-'));
            String[] v = base.split("\\.");
            int code = (parseInt(v[0]) * 10000 + parseInt(v[1]) * 100 + parseInt(v[2])) * 100 + n;
            return new Build(tag, tag.substring(3), "", "", "", tag.substring(3), code,
                    asset != null ? asset.optString("browser_download_url") : null, asset != null ? asset.optLong("size") : 0,
                    builtAt(asset, r));
        }
        return null;
    }

    /** The APK's own upload time, else the release's publish time, else 0. */
    static long builtAt(@Nullable JSONObject asset, JSONObject release) {
        long t = asset != null ? parseTime(asset.optString("created_at")) : 0;
        return t > 0 ? t : parseTime(release.optString("published_at"));
    }

    /** GitHub's "2026-11-28T09:13:16Z" as ms since the epoch; 0 when it isn't one. */
    static long parseTime(@Nullable String iso) {
        if (iso == null || iso.isEmpty()) {
            return 0;
        }
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return f.parse(iso).getTime();
        } catch (java.text.ParseException e) {
            return 0;
        }
    }

    /** ReTube_<ver>_<abi>.apk for the phone's first supported ABI, else the universal APK. */
    @Nullable
    static JSONObject pickAsset(@Nullable JSONArray assets, String[] abis) {
        if (assets == null) {
            return null;
        }
        List<String> wanted = new ArrayList<>();
        for (String abi : abis) {
            wanted.add("_" + abi + ".apk");
        }
        wanted.add("_universal.apk");
        for (String suffix : wanted) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a != null && a.optString("name").startsWith("ReTube_") && a.optString("name").endsWith(suffix)) {
                    return a;
                }
            }
        }
        return null;
    }

    /** version, code, branch, commit, pr from the notes' leading "key: value" lines. */
    static String[] noteFields(String body) {
        String[] f = {"", "", "", "", ""};
        String[] keys = {"version", "code", "branch", "commit", "pr"};
        for (String line : body.split("\r?\n")) {
            if (line.trim().isEmpty()) {
                break;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                break;
            }
            String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            for (int k = 0; k < keys.length; k++) {
                if (keys[k].equals(key)) {
                    f[k] = line.substring(colon + 1).trim();
                }
            }
        }
        return f;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------------------------
    // Download
    // ---------------------------------------------------------------------------------

    /** One running download; {@link #cancelDownload} marks it, and its late results are then ignored. */
    private static final class Job {
        volatile boolean cancelled;
        @Nullable volatile HttpURLConnection connection;
    }

    /**
     * Downloads {@code build}'s APK (a test build, or the stable release for Back to the release).
     * TestBuildDownloadService keeps the app in the foreground meanwhile, so leaving it (Home, another
     * app, the screen off) doesn't cut the transfer.
     */
    public static void download(Context context, Build build) {
        if (sDl == Dl.DOWNLOADING || build.apkUrl == null) {
            return;
        }
        Context app = context.getApplicationContext();
        Job job = new Job();
        sJob = job;
        sDl = Dl.DOWNLOADING;
        sDlTag = build.tag;
        sDlCommit = build.commit;
        sDlTitle = build.title;
        sBytes = 0;
        sTotal = build.apkSize;
        sFile = null;
        saved(app).edit().clear().apply();
        changed();
        TestBuildDownloadService.start(app);
        // A thread and a file of its own: a cancelled download that is stuck in a read holds up neither
        // the next one nor the list.
        new Thread(() -> {
            File dir = new File(app.getCacheDir(), DIR);
            File[] old = dir.listFiles();
            if (old != null) {
                for (File f : old) {
                    f.delete();
                }
            }
            dir.mkdirs();
            File part = new File(dir, "build-" + System.nanoTime() + ".part");
            File done = new File(dir, APK);
            boolean ok = false;
            try {
                if (!job.cancelled) {
                    fetch(job, build.apkUrl, part);
                    ok = !job.cancelled && part.length() > 0 && (build.apkSize <= 0 || part.length() == build.apkSize)
                            && part.renameTo(done);
                }
            } catch (Exception e) {
                if (!job.cancelled) {
                    Log.e(TAG, "downloading " + build.tag + " failed: " + e);
                }
            }
            if (!ok) {
                part.delete();
            }
            boolean success = ok;
            MAIN.post(() -> {
                if (sJob != job) {
                    return; // cancelled
                }
                sJob = null;
                sDl = success ? Dl.READY : Dl.FAILED;
                sFile = success ? done : null;
                if (success) {
                    saved(app).edit().putString("tag", build.tag).putString("commit", build.commit)
                            .putString("title", build.title).apply();
                }
                if (sListener == null) {
                    // The page isn't on screen to say so
                    TestBuildDownloadService.postFinished(app, build.title, success);
                }
                changed();
            });
        }, "TestBuildDownload").start();
    }

    private static void fetch(Job job, String url, File to) throws Exception {
        HttpURLConnection c = open(url);
        job.connection = c;
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            long lastPost = 0;
            int n;
            while (!job.cancelled && (n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total - lastPost > 256 * 1024) {
                    lastPost = total;
                    long soFar = total;
                    MAIN.post(() -> {
                        if (sJob == job) {
                            sBytes = soFar;
                            changed();
                        }
                    });
                }
            }
        } finally {
            job.connection = null;
        }
    }

    /** Stops the running download and drops what it had; the build can be downloaded again at once. */
    public static void cancelDownload() {
        Job job = sJob;
        if (job == null) {
            return;
        }
        job.cancelled = true;
        sJob = null;
        clearDownload();
        // Ends a stalled read now instead of at its 30 s timeout. Closing a socket is network work, so
        // not on the main thread.
        HttpURLConnection c = job.connection;
        if (c != null) {
            new Thread(c::disconnect, "TestBuildCancel").start();
        }
        changed();
    }

    private static void clearDownload() {
        sDl = Dl.NONE;
        sDlTag = null;
        sDlCommit = "";
        sDlTitle = "";
        sBytes = 0;
        sTotal = 0;
        sFile = null;
    }

    /**
     * Where {@code build}'s download is. A finished one counts only for the commit it was made from:
     * a push remakes the pre-release under the same tag, and the older APK isn't that build.
     */
    public static Dl dlStateOf(Build build) {
        if (!build.tag.equals(sDlTag)) {
            return Dl.NONE;
        }
        return sDl == Dl.DOWNLOADING || build.commit.equals(sDlCommit) ? sDl : Dl.NONE;
    }

    /** A build downloaded before Android closed the app is still ready to install. */
    public static void restoreDownload(Context context) {
        if (sDl != Dl.NONE) {
            return;
        }
        SharedPreferences saved = saved(context);
        String tag = saved.getString("tag", null);
        File file = new File(new File(context.getCacheDir(), DIR), APK);
        if (tag != null && file.isFile()) {
            sDl = Dl.READY;
            sDlTag = tag;
            sDlCommit = saved.getString("commit", "");
            sDlTitle = saved.getString("title", "");
            sFile = file;
        }
    }

    private static SharedPreferences saved(Context context) {
        return context.getSharedPreferences("retube_test_build", Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------------------------
    // What to test
    // ---------------------------------------------------------------------------------

    public interface NotesCallback {
        /** {@code notes}: null when GitHub couldn't be reached. */
        void onNotes(@Nullable TestNotes notes);
    }

    /** What the build's pull request says to test, from its description on GitHub. */
    public static void loadNotes(Build build, NotesCallback callback) {
        String key = build.tag + "@" + build.commit;
        TestNotes known = NOTES.get(key);
        if (known != null) {
            callback.onNotes(known);
            return;
        }
        WORKER.execute(() -> {
            TestNotes notes = null;
            try {
                if (build.pr.matches("\\d+")) {
                    notes = TestNotes.parse(new JSONObject(httpString(PULLS + build.pr)).optString("body"));
                } else {
                    notes = TestNotes.parse(""); // a build started by hand, with no pull request
                }
            } catch (Exception e) {
                Log.e(TAG, "reading pull request " + build.pr + " failed: " + e);
            }
            TestNotes result = notes;
            MAIN.post(() -> {
                if (result != null) {
                    NOTES.put(key, result);
                }
                callback.onNotes(result);
            });
        });
    }

    // ---------------------------------------------------------------------------------
    // Install
    // ---------------------------------------------------------------------------------

    public static boolean canInstallPackages(Context context) {
        return android.os.Build.VERSION.SDK_INT < 26 || context.getPackageManager().canRequestPackageInstalls();
    }

    /** Opens Android's "install unknown apps" screen for ReTube (the user taps the build again after). */
    public static void openInstallPermission(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
        } catch (ActivityNotFoundException ignored) {
            // No such screen: the installer asks in its own way
        }
    }

    /** Hands the downloaded APK to Android's installer, the way AppUpdates.install does. */
    public static boolean install(Activity activity) {
        if (sFile == null || !sFile.isFile()) {
            return false;
        }
        Uri uri = FileHelpers.getFileUri(activity, sFile);
        if (uri == null) {
            return false;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        String installer = AppUpdates.systemInstaller(activity.getPackageManager(), intent);
        if (installer != null) {
            intent.setPackage(installer);
        }
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.e(TAG, "no installer for the test build: " + e);
            return false;
        }
    }

    // ---------------------------------------------------------------------------------
    // HTTP
    // ---------------------------------------------------------------------------------

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(30_000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setInstanceFollowRedirects(true);
        if (c.getResponseCode() != 200) {
            throw new java.io.IOException("HTTP " + c.getResponseCode() + " for " + url);
        }
        return c;
    }

    private static String httpString(String url) throws Exception {
        try (InputStream in = open(url).getInputStream()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        }
    }
}
