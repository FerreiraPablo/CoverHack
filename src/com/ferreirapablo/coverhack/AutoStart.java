package com.ferreirapablo.coverhack;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Starts coverhackd automatically once Shizuku is running and permission has been granted. */
final class AutoStart {
    private static final String TAG = "CoverHack";
    private static final String KEY_AUTO_START = "auto_start_daemon";
    private static final AtomicBoolean STARTING = new AtomicBoolean(false);
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    private static Context appContext;

    private static final ShizukuClient.StateListener STATE_LISTENER = AutoStart::maybeStart;

    private AutoStart() {
    }

    static void attach(Context context) {
        appContext = context.getApplicationContext();
        ShizukuClient.addStateListener(STATE_LISTENER);
        maybeStart();
    }

    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_START, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_START, enabled).apply();
        if (enabled) {
            maybeStart();
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE);
    }

    private static void maybeStart() {
        final Context context = appContext;
        if (context == null) return;
        if (!isEnabled(context)) return;
        if (!ShizukuClient.hasPermission()) return;
        if (!STARTING.compareAndSet(false, true)) return;
        EXECUTOR.execute(() -> {
            try {
                // Network calls must stay off the main thread: this runs from Application.onCreate too.
                if (DaemonClient.ping()) return;
                Log.i(TAG, "auto-starting coverhackd");
                AssetDeployer.ensureDeployed(context, false);
                if (!DaemonClient.ping()) {
                    ShizukuClient.exec("sh " + Constants.DIR + "/start.sh");
                }
            } catch (Throwable t) {
                Log.w(TAG, "auto-start failed", t);
            } finally {
                STARTING.set(false);
            }
        });
    }
}
