package com.ferreirapablo.coverhack;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.widget.RemoteViews;

/**
 * Native cover-screen trigger widget. Samsung reports page visibility through widget options
 * ({@code visible=true/false}) and, on the alternate cover home path, through
 * {@link #ACTION_VISIBILITY_CHANGED}; both automatically open the user-selected cover launcher.
 */
public class AutoLaunchWidgetProvider extends AppWidgetProvider {
    private static final String TAG = "CoverHackAutoWidget";
    private static final String ACTION_OPEN_LAUNCHER =
            "com.ferreirapablo.coverhack.widget.AUTO_OPEN_LAUNCHER";
    private static final String ACTION_VISIBILITY_CHANGED =
            "com.samsung.android.sdk.subscreen.widget.action.VISIBILITY_CHANGED";
    private static final String EXTRA_VISIBLE = "visible";
    private static final long TRIGGER_DEBOUNCE_MS = 750;

    private static long sLastTriggerMs;

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, buildViews(context));
        }
    }

    /** Re-renders all placed trigger widgets (for example after the cover launcher changes). */
    static void refresh(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(
                new ComponentName(context, AutoLaunchWidgetProvider.class));
        for (int id : ids) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager,
                                          int appWidgetId, Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions);
        // Samsung's SubLauncher cover carousel reports page visibility through
        // AppWidgetManager.updateAppWidgetOptions(..., {"visible": true/false}).
        if (newOptions != null && newOptions.getBoolean(EXTRA_VISIBLE, false)) {
            trigger(context, "page visible (options)");
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_VISIBILITY_CHANGED.equals(action)) {
            if (intent.getBooleanExtra(EXTRA_VISIBLE, false)) {
                trigger(context, "page visible");
            }
            return;
        }
        if (ACTION_OPEN_LAUNCHER.equals(action)) {
            trigger(context, "tap");
            return;
        }
        super.onReceive(context, intent);
    }

    private void trigger(Context context, String reason) {
        long now = System.currentTimeMillis();
        synchronized (AutoLaunchWidgetProvider.class) {
            if (now - sLastTriggerMs < TRIGGER_DEBOUNCE_MS) {
                return;
            }
            sLastTriggerMs = now;
        }
        final PendingResult pendingResult = goAsync();
        final Context appContext = context.getApplicationContext();
        new Thread(() -> {
            try {
                CoverHackOps.launcher(appContext);
                Log.i(TAG, "auto launcher opened (" + reason + ")");
            } catch (Throwable t) {
                Log.w(TAG, "auto launcher failed (" + reason + ")", t);
            } finally {
                pendingResult.finish();
            }
        }, "coverhack-auto-launch").start();
    }

    private static RemoteViews buildViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(),
                R.layout.widget_auto_launch);
        views.setTextViewText(R.id.widget_auto_title,
                QuickActionsWidgetProvider.launcherButtonLabel(context));
        views.setOnClickPendingIntent(R.id.widget_auto_root, openLauncherIntent(context));
        return views;
    }

    private static PendingIntent openLauncherIntent(Context context) {
        Intent intent = new Intent(context, AutoLaunchWidgetProvider.class);
        intent.setAction(ACTION_OPEN_LAUNCHER);
        return PendingIntent.getBroadcast(context, 30, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
