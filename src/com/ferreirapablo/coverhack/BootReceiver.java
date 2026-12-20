package com.ferreirapablo.coverhack;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (ImeGuardService.isGuardEnabled(context) && ImeGuardService.hasPermission(context)) {
            try {
                context.startForegroundService(new Intent(context, ImeGuardService.class));
            } catch (Exception ignored) {
                // Ignore if the system disallows starting the foreground service here.
            }
        }
        if (AutoRotateService.isEnabled(context)) {
            try {
                context.startForegroundService(new Intent(context, AutoRotateService.class));
            } catch (Exception ignored) {
                // Ignore if the system disallows starting the foreground service here.
            }
        }
    }
}
