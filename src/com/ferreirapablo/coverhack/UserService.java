package com.ferreirapablo.coverhack;

import android.system.Os;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Runs in a separate process with the identity of the Shizuku backend (uid 2000 "shell" when
 * Shizuku was started through ADB / wireless debugging). This is what lets the app start and
 * control the native coverhackd daemon and execute the same shell commands coverhack.ps1 used.
 */
public class UserService extends ICoverHackService.Stub {
    private static final String TAG = "CoverHackUserService";
    private static final int MAX_OUTPUT = 2 * 1024 * 1024;

    public UserService() {
        Log.i(TAG, "created uid=" + Os.getuid());
    }

    @Override
    public void destroy() {
        Log.i(TAG, "destroy");
        System.exit(0);
    }

    @Override
    public String exec(String command) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            final Process p = process;
            final ByteArrayOutputStream sink = out;
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try (InputStream in = p.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        synchronized (sink) {
                            if (sink.size() < MAX_OUTPUT) {
                                sink.write(buf, 0, Math.min(n, MAX_OUTPUT - sink.size()));
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // Process went away; return whatever was collected.
                }
            }, "coverhack-exec-reader");
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(20, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
            }
            reader.join(600);
            synchronized (out) {
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } catch (Exception e) {
            if (process != null) {
                try {
                    process.destroyForcibly();
                } catch (Throwable ignored) {
                }
            }
            return "ERR: " + e;
        }
    }

    @Override
    public void writeFile(String path, byte[] data, boolean append) {
        if (path == null || !path.startsWith("/data/local/tmp/coverhack/")) {
            throw new SecurityException("refusing to write outside coverhack dir: " + path);
        }
        try {
            File file = new File(path);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(file, append)) {
                if (data != null) {
                    fos.write(data);
                }
            }
            // Make sure the shell and the daemon can read what we wrote.
            //noinspection ResultOfMethodCallIgnored
            file.setReadable(true, false);
        } catch (IOException e) {
            throw new RuntimeException("writeFile failed: " + e, e);
        }
    }
}
