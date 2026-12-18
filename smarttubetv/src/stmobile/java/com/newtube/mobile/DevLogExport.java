package com.newtube.mobile;

import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.FileHelpers;
import com.liskovsoft.smartyoutubetv2.common.misc.DiagnosticLog;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Settings › Developer › "Download log": the same redacted report "Send diagnostic log" builds,
 * saved where a file manager finds it, without a storage permission (as downloads do):
 * <ul>
 * <li>Android 10+: {@code Download/ReTube} through MediaStore.</li>
 * <li>Android 7-9: {@code Android/media/<package>/ReTube}, the public folder an app can write
 * there without a permission; a media scan makes it visible.</li>
 * </ul>
 */
public final class DevLogExport {
    private static final String TAG = DevLogging.TAG;
    private static final String FOLDER = "ReTube";
    private static final String MIME = "text/plain";

    private DevLogExport() {
    }

    /** Builds and saves the report off the main thread, then says where it went (with "Open"). */
    public static void download(Context context) {
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Saved saved;
            try {
                File report = DiagnosticLog.writeReport(app);
                String name = "retube-log-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
                saved = save(app, report, name);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "log download failed", e);
                main.post(() -> MobileSnackbar.show(app, R.string.mobile_settings_developer_download_failed));
                return;
            }
            Saved done = saved;
            main.post(() -> MobileSnackbar.show(app,
                    app.getString(R.string.mobile_settings_developer_downloaded, done.where),
                    app.getString(R.string.mobile_settings_developer_open), () -> open(app, done.uri)));
        }, "dev-log-download").start();
    }

    private static final class Saved {
        @Nullable final Uri uri;
        final String where;

        Saved(@Nullable Uri uri, String where) {
            this.uri = uri;
            this.where = where;
        }
    }

    private static Saved save(Context context, File report, String name) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, MIME);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + File.separator + FOLDER);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                throw new IOException("media store refused the file");
            }
            try (InputStream in = new FileInputStream(report); OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("media store file not writable");
                }
                copy(in, out);
            } catch (IOException | RuntimeException e) {
                resolver.delete(uri, null, null);
                throw e;
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return new Saved(uri, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "/" + name);
        }

        File[] dirs = context.getExternalMediaDirs();
        File base = dirs != null && dirs.length > 0 ? dirs[0] : null;
        File dir = base != null ? new File(base, FOLDER) : null;
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            throw new IOException("no external storage");
        }
        File file = new File(dir, name);
        try (InputStream in = new FileInputStream(report); OutputStream out = new FileOutputStream(file)) {
            copy(in, out);
        }
        MediaScannerConnection.scanFile(context, new String[] {file.getAbsolutePath()}, new String[] {MIME}, null);
        return new Saved(FileHelpers.getFileUri(context, file),
                "Android/media/" + context.getPackageName() + "/" + FOLDER + "/" + name);
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
    }

    private static void open(Context context, @Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(view);
        } catch (ActivityNotFoundException e) {
            MobileSnackbar.show(context, R.string.mobile_settings_developer_no_viewer);
        }
    }
}
