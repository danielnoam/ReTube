package com.newtube.mobile.ui.playback;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.mylogger.Log;

import java.util.Collections;

/**
 * NEWTUBE(ear detection): scans for AirPods/Beats status messages while a video plays through
 * Bluetooth earphones, and says when a bud comes out of an ear and when it is back
 * ({@link EarDetectionTracker}). MobilePlaybackService decides what to do with that.
 *
 * <p>Battery: the scan runs only while it is wanted ({@link #setWanted}), only while the sound goes
 * to Bluetooth, uses {@link ScanSettings#SCAN_MODE_BALANCED}, and is filtered in the Bluetooth chip
 * to Apple's status message, so the app is woken only by those. A stop is delayed by
 * {@link #STOP_DELAY_MS}: Android blocks an app that starts more than 5 scans in 30 s, and a run of
 * pause/play taps would otherwise do that.</p>
 */
public final class EarDetectionMonitor {
    private static final String TAG = "EarDetection";
    private static final long STOP_DELAY_MS = 15_000;
    private static final int TYPE_BLE_HEADSET = 26; // AudioDeviceInfo.TYPE_BLE_HEADSET, API 31

    public interface Listener {
        void onBudRemoved();

        void onBudsBack();
    }

    private final Context mContext;
    private final Listener mListener;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final EarDetectionTracker mTracker = new EarDetectionTracker();
    private final Runnable mStop = this::stopScan;
    @Nullable
    private BluetoothLeScanner mScanner;
    private boolean mScanning;
    private boolean mWanted;
    /** Earphones connected or gone while a video plays: the scan may now be needed, or not. */
    private final AudioDeviceCallback mRouteCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            setWanted(mWanted);
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            setWanted(mWanted);
        }
    };

    private final ScanCallback mCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            onResult(result);
        }

        @Override
        public void onScanFailed(int errorCode) {
            Log.w(TAG, "scan failed: " + errorCode);
            mScanning = false;
        }
    };

    public EarDetectionMonitor(@NonNull Context context, @NonNull Listener listener) {
        mContext = context.getApplicationContext();
        mListener = listener;
        AudioManager audio = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (audio != null) {
            audio.registerAudioDeviceCallback(mRouteCallback, mHandler);
        }
    }

    /** Called on every play/pause change; cheap when nothing changes. Main thread. */
    public void setWanted(boolean wanted) {
        mWanted = wanted;
        boolean can = wanted && EarDetectionPrefs.isPauseOn(mContext)
                && EarDetectionPrefs.hasPermission(mContext) && isBluetoothOutput();
        if (can) {
            mHandler.removeCallbacks(mStop);
            startScan();
        } else if (mScanning) {
            mHandler.removeCallbacks(mStop);
            mHandler.postDelayed(mStop, wanted ? 0 : STOP_DELAY_MS);
        }
    }

    public void release() {
        AudioManager audio = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (audio != null) {
            audio.unregisterAudioDeviceCallback(mRouteCallback);
        }
        mWanted = false;
        mHandler.removeCallbacks(mStop);
        stopScan();
    }

    private void startScan() {
        if (mScanning) {
            return;
        }
        BluetoothManager manager = (BluetoothManager) mContext.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = manager != null ? manager.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            return;
        }
        mScanner = adapter.getBluetoothLeScanner();
        if (mScanner == null) {
            return;
        }
        ScanFilter filter = new ScanFilter.Builder()
                .setManufacturerData(AirPodsAdvert.APPLE_ID,
                        new byte[] {(byte) AirPodsAdvert.TYPE_PROXIMITY_PAIRING},
                        new byte[] {(byte) 0xFF})
                .build();
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                .build();
        try {
            mScanner.startScan(Collections.singletonList(filter), settings, mCallback);
            mScanning = true;
            mTracker.reset();
            Log.d(TAG, "scan started");
        } catch (SecurityException | IllegalStateException e) {
            Log.w(TAG, "scan not started: " + e);
        }
    }

    private void stopScan() {
        if (!mScanning) {
            return;
        }
        mScanning = false;
        try {
            if (mScanner != null) {
                mScanner.stopScan(mCallback);
            }
        } catch (SecurityException | IllegalStateException e) {
            // Bluetooth turned off or the permission was taken away: the scan is gone anyway.
        }
        Log.d(TAG, "scan stopped");
    }

    private void onResult(ScanResult result) {
        ScanRecord record = result.getScanRecord();
        if (record == null) {
            return;
        }
        AirPodsAdvert advert = AirPodsAdvert.parse(record.getManufacturerSpecificData(AirPodsAdvert.APPLE_ID));
        int event = mTracker.onAdvert(advert, result.getRssi(), SystemClock.elapsedRealtime());
        if (event == EarDetectionTracker.NONE) {
            return;
        }
        Log.d(TAG, (event == EarDetectionTracker.REMOVED ? "bud removed" : "buds back")
                + " rssi=" + result.getRssi() + " inEars=" + (advert != null ? advert.budsInEars : -1));
        mHandler.post(() -> {
            if (!mScanning) {
                return;
            }
            if (event == EarDetectionTracker.REMOVED) {
                mListener.onBudRemoved();
            } else {
                mListener.onBudsBack();
            }
        });
    }

    /** Sound going to Bluetooth earphones; on the speaker or wired, nobody's ears are involved. */
    private boolean isBluetoothOutput() {
        AudioManager audio = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) {
            return false;
        }
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = device.getType();
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == TYPE_BLE_HEADSET) {
                return true;
            }
        }
        return false;
    }
}
