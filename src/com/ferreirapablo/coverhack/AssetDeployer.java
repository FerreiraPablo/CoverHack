package com.ferreirapablo.coverhack;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Pushes the bundled daemon binary and helper scripts to /data/local/tmp/coverhack via Shizuku. */
final class AssetDeployer {
    private static final String TAG = "CoverHack";
    private static final String[] FILES = {
            "coverhackd",
            "start.sh",
            "stop.sh",
            "ctl.sh",
            "coverhack.sh",
            "allow_extra.txt",
            "allow_exclude.txt"
    };

    private AssetDeployer() {
    }

    static synchronized void ensureDeployed(Context context, boolean force) throws Exception {
        Context app = context.getApplicationContext();
        int version = 1;
        try {
            version = app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0).versionCode;
        } catch (Throwable ignored) {
        }
        SharedPreferences prefs = app.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE);
        if (!force && prefs.getInt("deployed_version", -1) == version) {
            String check = ShizukuClient.exec(
                    "test -x " + Constants.DAEMON + " && test -f " + Constants.DIR
                            + "/allow_extra.txt && echo ok");
            if (check != null && check.contains("ok")) {
                return;
            }
        }
        Log.i(TAG, "deploying daemon assets to " + Constants.DIR);
        ShizukuClient.exec("mkdir -p " + Constants.DIR);
        for (String name : FILES) {
            byte[] data;
            try (InputStream in = app.getAssets().open(name)) {
                data = readAll(in);
            }
            ShizukuClient.writeFile(Constants.DIR + "/" + name, data);
        }
        ShizukuClient.exec("chmod 755 " + Constants.DIR + "/*");
        prefs.edit().putInt("deployed_version", version).apply();
    }

    static byte[] readAsset(Context context, String name) throws Exception {
        try (InputStream in = context.getAssets().open(name)) {
            return readAll(in);
        }
    }

    static String readAssetText(Context context, String name) throws Exception {
        return new String(readAsset(context, name), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
