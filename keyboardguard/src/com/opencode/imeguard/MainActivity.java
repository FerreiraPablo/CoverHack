package com.opencode.imeguard;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView permissionView;
    private TextView serviceView;
    private TextView keyboardView;
    private TextView imeView;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        setContentView(buildUi());
        if (ImeGuardService.hasPermission(this)) {
            if (!ImeGuardService.isRunning()) {
                startService();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresher);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));

        TextView title = new TextView(this);
        title.setText("Keyboard Guard");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Disables on-screen keyboards while a physical keyboard is connected.");
        subtitle.setPadding(0, dp(6), 0, dp(16));
        root.addView(subtitle);

        permissionView = addLine(root);
        serviceView = addLine(root);
        keyboardView = addLine(root);
        imeView = addLine(root);

        Button startBtn = new Button(this);
        startBtn.setText("Start Guard");
        startBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ImeGuardService.hasPermission(MainActivity.this)) {
                    showGrantToast();
                    return;
                }
                startService();
                refresh();
            }
        });
        root.addView(startBtn);

        Button stopBtn = new Button(this);
        stopBtn.setText("Stop Guard");
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, ImeGuardService.class));
                refresh();
            }
        });
        root.addView(stopBtn);

        Button syncBtn = new Button(this);
        syncBtn.setText("Sync Now");
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ImeGuardService.hasPermission(MainActivity.this)) {
                    showGrantToast();
                    return;
                }
                ImeGuardService.performSync(MainActivity.this, null);
                refresh();
                Toast.makeText(MainActivity.this, "Synced", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(syncBtn);

        TextView help = new TextView(this);
        help.setText("If IMEs are not toggling, grant the privileged permission once via ADB:\n\n"
                + "adb shell pm grant com.opencode.imeguard android.permission.WRITE_SECURE_SETTINGS");
        help.setPadding(0, dp(20), 0, 0);
        help.setTextSize(13);
        root.addView(help);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        return scroll;
    }

    private TextView addLine(LinearLayout parent) {
        TextView tv = new TextView(this);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(14);
        tv.setPadding(0, dp(4), 0, dp(4));
        parent.addView(tv);
        return tv;
    }

    private void showGrantToast() {
        Toast.makeText(this,
                "Run once: adb shell pm grant com.opencode.imeguard android.permission.WRITE_SECURE_SETTINGS",
                Toast.LENGTH_LONG).show();
    }

    private void startService() {
        try {
            startForegroundService(new Intent(this, ImeGuardService.class));
        } catch (Exception e) {
            Toast.makeText(this, "Failed to start service: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void refresh() {
        boolean granted = ImeGuardService.hasPermission(this);
        boolean connected = ImeGuardService.isPhysicalKeyboardConnected(this);
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_INPUT_METHODS);
        String def = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);

        permissionView.setText("Permission: " + (granted ? "granted" : "NOT granted"));
        serviceView.setText("Guard service: " + (ImeGuardService.isRunning() ? "running" : "stopped"));
        keyboardView.setText("Physical keyboard: " + (connected ? "CONNECTED" : "not connected"));
        imeView.setText("Enabled IMEs: " + (enabled == null || enabled.isEmpty() ? "(none)" : enabled)
                + "\nDefault IME: " + (def == null || def.isEmpty() ? "(none)" : def));
    }
}
