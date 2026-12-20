package com.ferreirapablo.coverhack;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import rikka.shizuku.Shizuku;

/**
 * Small synchronous wrapper around Shizuku's UserService. UI code runs operations on a worker
 * thread and this class waits for the shell-UID service to be connected.
 */
public final class ShizukuClient {
    private static final String TAG = "CoverHack";
    public static final int PERMISSION_REQUEST_CODE = 4242;

    public interface StateListener {
        void onShizukuStateChanged();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object BIND_LOCK = new Object();
    private static final List<StateListener> LISTENERS = new CopyOnWriteArrayList<>();

    private static Context appContext;
    private static boolean initialized;
    private static volatile ICoverHackService service;
    private static boolean binding;
    private static long bindStartedAt;
    private static Shizuku.UserServiceArgs userServiceArgs;

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            synchronized (BIND_LOCK) {
                service = ICoverHackService.Stub.asInterface(binder);
                binding = false;
            }
            Log.i(TAG, "Shizuku user service connected");
            notifyStateChanged();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            synchronized (BIND_LOCK) {
                service = null;
                binding = false;
            }
            Log.i(TAG, "Shizuku user service disconnected");
            notifyStateChanged();
        }
    };

    private static final Shizuku.OnBinderReceivedListener BINDER_RECEIVED = () -> {
        Log.i(TAG, "Shizuku binder received");
        notifyStateChanged();
        if (hasPermission()) {
            bindIfNeeded();
        }
    };

    private static final Shizuku.OnBinderDeadListener BINDER_DEAD = () -> {
        Log.i(TAG, "Shizuku binder dead");
        synchronized (BIND_LOCK) {
            service = null;
            binding = false;
        }
        notifyStateChanged();
    };

    private static final Shizuku.OnRequestPermissionResultListener PERMISSION_RESULT =
            (requestCode, grantResult) -> {
                Log.i(TAG, "Shizuku permission result: " + grantResult);
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindIfNeeded();
                }
                notifyStateChanged();
            };

    private ShizukuClient() {
    }

    public static synchronized void init(Context context) {
        if (initialized) {
            return;
        }
        appContext = context.getApplicationContext();
        initialized = true;
        int versionCode = 1;
        try {
            versionCode = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0).versionCode;
        } catch (Throwable ignored) {
        }
        userServiceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(appContext.getPackageName(), UserService.class.getName()))
                .daemon(false)
                .processNameSuffix("service")
                .debuggable(false)
                .version(versionCode);
        try {
            Shizuku.addBinderReceivedListenerSticky(BINDER_RECEIVED);
            Shizuku.addBinderDeadListener(BINDER_DEAD);
            Shizuku.addRequestPermissionResultListener(PERMISSION_RESULT);
        } catch (Throwable t) {
            Log.w(TAG, "Shizuku init failed", t);
        }
    }

    public static void addStateListener(StateListener listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeStateListener(StateListener listener) {
        LISTENERS.remove(listener);
    }

    private static void notifyStateChanged() {
        MAIN.post(() -> {
            for (StateListener listener : LISTENERS) {
                try {
                    listener.onShizukuStateChanged();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static boolean isBinderAlive() {
        if (!initialized) {
            return false;
        }
        try {
            return !Shizuku.isPreV11() && Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        if (!isBinderAlive()) {
            return false;
        }
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isServiceConnected() {
        ICoverHackService s = service;
        try {
            return s != null && s.asBinder().pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestPermission() {
        if (!isBinderAlive()) {
            return;
        }
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE);
        } catch (Throwable t) {
            Log.w(TAG, "requestPermission failed", t);
        }
    }

    public static boolean openShizuku(Context context) {
        try {
            android.content.Intent intent = context.getPackageManager()
                    .getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (intent != null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void bindIfNeeded() {
        if (!hasPermission()) {
            return;
        }
        synchronized (BIND_LOCK) {
            if (service != null && service.asBinder().pingBinder()) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (binding && now - bindStartedAt < 10_000) {
                return;
            }
            binding = true;
            bindStartedAt = now;
        }
        MAIN.post(() -> {
            try {
                if (!hasPermission()) {
                    synchronized (BIND_LOCK) {
                        binding = false;
                    }
                    return;
                }
                Shizuku.bindUserService(userServiceArgs, CONNECTION);
            } catch (Throwable t) {
                Log.w(TAG, "bindUserService failed", t);
                synchronized (BIND_LOCK) {
                    binding = false;
                }
            }
        });
    }

    public static void warmUp() {
        if (hasPermission()) {
            bindIfNeeded();
        }
    }

    public static ICoverHackService requireService(long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (true) {
            ICoverHackService s = service;
            if (s != null) {
                try {
                    if (s.asBinder().pingBinder()) {
                        return s;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!hasPermission()) {
                throw new IllegalStateException("Shizuku permission not granted");
            }
            bindIfNeeded();
            if (SystemClock.uptimeMillis() >= deadline) {
                if (!isBinderAlive()) {
                    throw new IllegalStateException("Shizuku is not running");
                }
                if (!hasPermission()) {
                    throw new IllegalStateException("Shizuku permission not granted");
                }
                throw new IllegalStateException("Shizuku user service is not connected");
            }
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while connecting to Shizuku");
            }
        }
    }

    public static String exec(String command) throws Exception {
        return requireService(7_000).exec(command);
    }

    public static void writeFile(String path, byte[] data) throws Exception {
        ICoverHackService s = requireService(7_000);
        final int chunkSize = 256 * 1024;
        if (data == null || data.length == 0) {
            s.writeFile(path, new byte[0], false);
            return;
        }
        int offset = 0;
        while (offset < data.length) {
            int len = Math.min(chunkSize, data.length - offset);
            byte[] chunk = new byte[len];
            System.arraycopy(data, offset, chunk, 0, len);
            s.writeFile(path, chunk, offset > 0);
            offset += len;
        }
    }

    public static void writeTextFile(String path, String text) throws Exception {
        writeFile(path, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
