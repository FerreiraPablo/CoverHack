package com.ferreirapablo.coverhack;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.OrientationEventListener;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Auto-rotate mode: listens to device orientation and rotates display 1 via coverhackd. */
public class AutoRotateService extends Service {
    private static final String TAG = "CoverHackAutoRotate";
    private static final String CHANNEL_ID = "coverhack_auto_rotate";
    private static final int NOTIF_ID = 2;
    private static final String KEY_AUTO_ROTATE = "auto_rotate_enabled";
    private static final long DEBOUNCE_MS = 650;
    // Gravity along z (out of the screen) above this means the phone is lying nearly flat;
    // orientation from x/y is unreliable there, so keep the current rotation instead of spinning.
    private static final float FLAT_Z_THRESHOLD = 8.5f;

    private static volatile boolean running = false;
    private static volatile int currentRotation = -1;

    private Handler handler;
    private ExecutorService io;
    private SensorManager sensorManager;
    private Sensor accelerometer;
    private SensorEventListener accelerometerListener;
    private volatile boolean flat = false;
    private int lastOrientation = OrientationEventListener.ORIENTATION_UNKNOWN;
    private OrientationEventListener listener;
    private int pendingRotation = -1;
    private Runnable pendingApply;
    private volatile Runnable retryRunnable;

    public static boolean isRunning() {
        return running;
    }

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_ROTATE, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_ROTATE, enabled).apply();
    }

    /** Maps OrientationEventListener degrees to wm user-rotation values (0..3). */
    static int rotationForOrientation(int orientation) {
        if (orientation == OrientationEventListener.ORIENTATION_UNKNOWN) {
            return -1;
        }
        if (orientation >= 45 && orientation < 135) {
            return 3; // Surface.ROTATION_270
        }
        if (orientation >= 135 && orientation < 225) {
            return 2; // Surface.ROTATION_180
        }
        if (orientation >= 225 && orientation < 315) {
            return 1; // Surface.ROTATION_90
        }
        return 0; // Surface.ROTATION_0
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        createChannel();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notification);
        }

        handler = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accelerometer != null) {
                accelerometerListener = new SensorEventListener() {
                    @Override
                    public void onSensorChanged(SensorEvent event) {
                        if (event.values.length < 3) return;
                        boolean nowFlat = Math.abs(event.values[2]) > FLAT_Z_THRESHOLD;
                        if (nowFlat != flat) {
                            flat = nowFlat;
                            if (flat) {
                                Log.i(TAG, "phone is nearly flat; holding current rotation");
                                cancelPending();
                            } else if (lastOrientation != OrientationEventListener.ORIENTATION_UNKNOWN) {
                                handleOrientation(lastOrientation);
                            }
                        }
                    }

                    @Override
                    public void onAccuracyChanged(Sensor sensor, int accuracy) {
                    }
                };
                sensorManager.registerListener(accelerometerListener, accelerometer,
                        SensorManager.SENSOR_DELAY_NORMAL);
            }
        }

        listener = new OrientationEventListener(this, SensorManager.SENSOR_DELAY_NORMAL) {
            @Override
            public void onOrientationChanged(int orientation) {
                lastOrientation = orientation;
                if (flat) return;
                handleOrientation(orientation);
            }
        };
        if (listener.canDetectOrientation()) {
            listener.enable();
            Log.i(TAG, "auto-rotate listener enabled");
        } else {
            Log.w(TAG, "orientation sensor not available");
        }
    }

    private void handleOrientation(int orientation) {
        if (flat) return;
        int rotation = rotationForOrientation(orientation);
        if (rotation < 0) return;
        if (rotation == currentRotation) {
            cancelPending();
            return;
        }
        if (rotation == pendingRotation) return;
        cancelPending();
        pendingRotation = rotation;
        final int target = rotation;
        pendingApply = () -> {
            pendingRotation = -1;
            pendingApply = null;
            applyRotation(target);
        };
        handler.postDelayed(pendingApply, DEBOUNCE_MS);
    }

    private void cancelPending() {
        if (pendingApply != null) {
            handler.removeCallbacks(pendingApply);
            pendingApply = null;
        }
        pendingRotation = -1;
    }

    private void applyRotation(int rotation) {
        if (!running) return;
        io.execute(() -> {
            if (!running) return;
            String reply = DaemonClient.send("rotate " + rotation, 900);
            if (reply == null || !reply.startsWith("ok")) {
                try {
                    ShizukuClient.exec("wm fixed-to-user-rotation -d 1 enabled; "
                            + "wm user-rotation -d 1 lock " + rotation);
                    reply = "ok";
                } catch (Throwable t) {
                    Log.w(TAG, "rotate failed (daemon and Shizuku unavailable)", t);
                }
            }
            if (reply != null && reply.startsWith("ok")) {
                currentRotation = rotation;
                Log.i(TAG, "auto-rotate -> " + rotation + " (" + orientationDegrees(rotation) + " deg)");
                handler.post(() -> {
                    if (retryRunnable != null) {
                        handler.removeCallbacks(retryRunnable);
                        retryRunnable = null;
                    }
                });
            } else if (running) {
                // Retry shortly if neither the daemon nor Shizuku was ready yet.
                if (retryRunnable != null) handler.removeCallbacks(retryRunnable);
                retryRunnable = () -> {
                    retryRunnable = null;
                    applyRotation(rotation);
                };
                handler.postDelayed(retryRunnable, 2000);
            }
        });
    }

    private static int orientationDegrees(int rotation) {
        return rotation * 90;
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Auto-rotate", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Rotates the cover display based on device orientation.");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent intent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_rotate)
                .setContentTitle("CoverHack Auto-rotate")
                .setContentText("Following device orientation")
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(pi)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (listener != null) {
            listener.disable();
        }
        if (sensorManager != null && accelerometerListener != null) {
            sensorManager.unregisterListener(accelerometerListener);
        }
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
        if (io != null) {
            io.shutdownNow();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
