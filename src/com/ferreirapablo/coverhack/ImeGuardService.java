package com.ferreirapablo.coverhack;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.InputDevice;

/** Keyboard Guard: disables soft keyboards while a physical keyboard is connected. */
public class ImeGuardService extends Service {
    public static final String TAG = "KeyboardGuard";

    public static final String GBOARD =
            "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME";
    public static final String VOICE =
            "com.google.android.tts/com.google.android.apps.speech.tts.googletts.settings.asr.voiceime.VoiceInputMethodService";
    public static final String DEFAULT_ENABLED = GBOARD + ":" + VOICE;
    public static final String DEFAULT_DEFAULT = GBOARD;

    private static final String PREFS = "ime_guard";
    private static final String KEY_SAVED = "saved_valid";
    private static final String KEY_ENABLED = "saved_enabled";
    private static final String KEY_DEFAULT = "saved_default";
    private static final String KEY_GUARD_ENABLED = "ime_guard_enabled";

    private static final String CHANNEL_ID = "keyboard_guard";
    private static final int NOTIF_ID = 1;

    private static volatile boolean running = false;

    private Handler handler;
    private InputManager inputManager;
    private InputManager.InputDeviceListener listener;
    private Boolean lastConnected = null;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            syncAndUpdate();
            handler.postDelayed(this, 2000);
        }
    };

    public static boolean isRunning() {
        return running;
    }

    public static boolean isGuardEnabled(Context ctx) {
        return ctx.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_GUARD_ENABLED, true);
    }

    public static void setGuardEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_GUARD_ENABLED, enabled).apply();
    }

    public static boolean hasPermission(Context ctx) {
        return ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isPhysicalKeyboardConnected(Context ctx) {
        InputManager im = (InputManager) ctx.getSystemService(Context.INPUT_SERVICE);
        if (im == null) {
            return false;
        }
        int[] ids = im.getInputDeviceIds();
        if (ids == null) {
            return false;
        }
        for (int id : ids) {
            InputDevice device = im.getInputDevice(id);
            if (device == null) {
                continue;
            }
            if (device.isExternal() && !device.isVirtual()
                    && (device.getSources() & InputDevice.SOURCE_KEYBOARD) != 0) {
                return true;
            }
        }
        return false;
    }

    public static boolean performSync(Context ctx, boolean[] outs) {
        boolean connected = isPhysicalKeyboardConnected(ctx);
        if (outs != null && outs.length > 0) {
            outs[0] = connected;
        }
        if (!hasPermission(ctx)) {
            Log.w(TAG, "WRITE_SECURE_SETTINGS not granted; cannot toggle IMEs");
            return false;
        }

        ContentResolver cr = ctx.getContentResolver();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String enabled = Settings.Secure.getString(cr, Settings.Secure.ENABLED_INPUT_METHODS);
        if (enabled == null) {
            enabled = "";
        }
        String def = Settings.Secure.getString(cr, Settings.Secure.DEFAULT_INPUT_METHOD);
        if (def == null) {
            def = "";
        }

        if (connected) {
            if (!sp.getBoolean(KEY_SAVED, false)) {
                String saveEnabled = enabled.isEmpty() ? DEFAULT_ENABLED : enabled;
                String saveDefault = def.isEmpty() ? DEFAULT_DEFAULT : def;
                sp.edit()
                        .putBoolean(KEY_SAVED, true)
                        .putString(KEY_ENABLED, saveEnabled)
                        .putString(KEY_DEFAULT, saveDefault)
                        .apply();
                Log.i(TAG, "Saved IME restore state: enabled=" + saveEnabled + " default=" + saveDefault);
            }
            if (!enabled.isEmpty() || !def.isEmpty()) {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_INPUT_METHODS, "");
                Settings.Secure.putString(cr, Settings.Secure.DEFAULT_INPUT_METHOD, "");
                Log.i(TAG, "Physical keyboard connected -> disabled software keyboards");
            }
        } else {
            if (enabled.isEmpty() && def.isEmpty()) {
                String restoreEnabled = sp.getString(KEY_ENABLED, DEFAULT_ENABLED);
                String restoreDefault = sp.getString(KEY_DEFAULT, DEFAULT_DEFAULT);
                if (restoreEnabled == null || restoreEnabled.isEmpty()) {
                    restoreEnabled = DEFAULT_ENABLED;
                }
                if (restoreDefault == null || restoreDefault.isEmpty()) {
                    restoreDefault = DEFAULT_DEFAULT;
                }
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_INPUT_METHODS, restoreEnabled);
                Settings.Secure.putString(cr, Settings.Secure.DEFAULT_INPUT_METHOD, restoreDefault);
                Log.i(TAG, "Physical keyboard disconnected -> restored software keyboards");
            }
        }
        return true;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;

        createChannel();
        Notification notification = buildNotification(isPhysicalKeyboardConnected(this));
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notification);
        }

        handler = new Handler(Looper.getMainLooper());
        inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
        if (inputManager != null) {
            listener = new InputManager.InputDeviceListener() {
                @Override
                public void onInputDeviceAdded(int deviceId) {
                    syncAndUpdate();
                }

                @Override
                public void onInputDeviceRemoved(int deviceId) {
                    syncAndUpdate();
                }

                @Override
                public void onInputDeviceChanged(int deviceId) {
                    syncAndUpdate();
                }
            };
            inputManager.registerInputDeviceListener(listener, handler);
        }
        handler.post(tick);
    }

    private void syncAndUpdate() {
        boolean[] connected = new boolean[1];
        performSync(this, connected);
        boolean now = connected[0];
        if (lastConnected == null || lastConnected != now) {
            lastConnected = now;
            Log.i(TAG, "Keyboard state: " + (now ? "connected" : "disconnected"));
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(now));
            }
        }
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel channel =
                new NotificationChannel(CHANNEL_ID, "Keyboard Guard", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Watches for physical keyboards and toggles software keyboards.");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification(boolean connected) {
        Intent intent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = connected
                ? "Physical keyboard connected - software keyboards disabled"
                : "No physical keyboard - software keyboards enabled";
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_keyboard)
                .setContentTitle("CoverHack Keyboard Guard")
                .setContentText(text)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(pi);
        return builder.build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (handler != null) {
            handler.removeCallbacks(tick);
        }
        if (inputManager != null && listener != null) {
            inputManager.unregisterInputDeviceListener(listener);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
