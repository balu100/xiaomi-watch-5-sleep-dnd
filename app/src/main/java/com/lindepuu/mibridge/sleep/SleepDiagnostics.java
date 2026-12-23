package com.lindepuu.mibridge.sleep;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.time.Instant;

/**
 * Opt-in debug-build diagnostics. Called only on the default process main
 * thread, including preference changes and Binder results posted to main.
 * Does not drive monitoring, alarms, state acceptance or DND.
 */
public final class SleepDiagnostics {
    private static final String TAG = "SleepDND";
    private static final String PREFS = "sleep_diagnostics";
    private static final String ENABLED = "enabled";
    private static final String RAW = "sleep-events";
    private static final String IMPORTANT = "sleep-transitions";
    private static final int RAW_BYTES = 16 * 1024;
    private static final int IMPORTANT_BYTES = 64 * 1024;
    private static final SleepDiagnosticBuffer buffer = new SleepDiagnosticBuffer();
    private static Boolean enabled;
    private static String version;
    private static boolean reportedWriteFailure;

    private SleepDiagnostics() {}

    public static boolean isAvailable(Context context) {
        return (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        if (!isAvailable(context)) return false;
        if (enabled == null) {
            try {
                enabled = prefs(context).getBoolean(ENABLED, false);
            } catch (RuntimeException e) {
                enabled = false;
                Log.w(TAG, "Sleep log preference unavailable; diagnostics disabled");
            }
        }
        return enabled;
    }

    /**
     * The requested setting applies in this process immediately. False return
     * means it could not be durably saved. Disabling retains existing exports.
     */
    public static boolean setEnabled(Context context, boolean value) {
        if (!isAvailable(context)) return false;
        if (isEnabled(context) && !value) {
            critical(context, "Diagnostic capture stopping");
        }
        enabled = value;
        buffer.reset();
        reportedWriteFailure = false;
        boolean saved;
        try {
            saved = prefs(context).edit().putBoolean(ENABLED, value).commit();
        } catch (RuntimeException e) {
            saved = false;
        }
        if (value) critical(context, "Diagnostic capture started; preference persisted=" + saved);
        return saved;
    }

    static void raw(Context context, String event) {
        if (!isEnabled(context)) return;
        buffer.record(event, SystemClock.elapsedRealtime(),
                line -> write(context, RAW, RAW_BYTES, line));
    }

    public static void critical(Context context, String event) {
        if (!isEnabled(context)) return;
        // Preserve the tail of a burst at a meaningful transition. The raw
        // file has its own rotation budget and can never evict this timeline.
        buffer.flush(line -> write(context, RAW, RAW_BYTES, line));
        write(context, IMPORTANT, IMPORTANT_BYTES, event);
    }

    private static void write(Context context, String name, int limit, String event) {
        // App-local log and logcat both obey the single opt-in.
        String safe = event.replace('\n', ' ').replace('\r', ' ');
        if (safe.length() > 2048) safe = safe.substring(0, 2048) + " [truncated]";
        if (version == null) {
            try {
                version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
            } catch (Exception e) {
                version = "unknown";
            }
        }
        String enriched = "version=" + version + " pid=" + Process.myPid()
                + " elapsed=" + SystemClock.elapsedRealtime() + "ms " + safe;
        Log.i(TAG, enriched);
        try {
            SleepDiagnosticBuffer.append(context.createDeviceProtectedStorageContext()
                    .getNoBackupFilesDir(), name, limit, Instant.now() + " " + enriched);
        } catch (IOException | RuntimeException e) {
            if (!reportedWriteFailure) {
                reportedWriteFailure = true;
                Log.w(TAG, "Optional diagnostic storage unavailable; logcat still available", e);
            }
        }
    }
}
