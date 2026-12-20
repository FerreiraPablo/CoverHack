package com.ferreirapablo.coverhack;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.RemoteViews;

/** Native app widget (Flex Window / cover screen) with one-tap cover actions. */
public class QuickActionsWidgetProvider extends AppWidgetProvider {
    private static final String TAG = "CoverHackWidget";
    private static final String ACTION_RECENTS =
            "com.ferreirapablo.coverhack.widget.RECENTS";
    private static final String ACTION_LAUNCHER =
            "com.ferreirapablo.coverhack.widget.LAUNCHER";
    private static final String ACTION_ROTATE =
            "com.ferreirapablo.coverhack.widget.ROTATE";
    private static final String EXTRA_ROTATION = "rotation";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, buildViews(context));
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_RECENTS.equals(action) || ACTION_LAUNCHER.equals(action)
                || ACTION_ROTATE.equals(action)) {
            final PendingResult pendingResult = goAsync();
            final Context appContext = context.getApplicationContext();
            final int rotation = intent.getIntExtra(EXTRA_ROTATION, 0);
            new Thread(() -> {
                try {
                    performAction(appContext, action, rotation);
                } catch (Throwable t) {
                    Log.w(TAG, "widget action failed: " + action, t);
                } finally {
                    pendingResult.finish();
                }
            }, "coverhack-widget").start();
            return;
        }
        super.onReceive(context, intent);
    }

    private static void performAction(Context context, String action, int rotation)
            throws Exception {
        if (ACTION_RECENTS.equals(action)) {
            CoverHackOps.recents();
            Log.i(TAG, "widget: recents");
        } else if (ACTION_LAUNCHER.equals(action)) {
            CoverHackOps.launcher(context);
            Log.i(TAG, "widget: launcher");
        } else if (ACTION_ROTATE.equals(action)) {
            CoverHackOps.rotate(rotation);
            Log.i(TAG, "widget: rotate " + rotation);
        }
    }

    private static RemoteViews buildViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_quick_actions);

        views.setOnClickPendingIntent(R.id.widget_open, openAppIntent(context));
        views.setOnClickPendingIntent(R.id.widget_recents,
                actionIntent(context, ACTION_RECENTS, 0, 1));
        views.setOnClickPendingIntent(R.id.widget_launcher,
                actionIntent(context, ACTION_LAUNCHER, 0, 2));
        views.setOnClickPendingIntent(R.id.widget_rotate_0,
                actionIntent(context, ACTION_ROTATE, 0, 10));
        views.setOnClickPendingIntent(R.id.widget_rotate_90,
                actionIntent(context, ACTION_ROTATE, 1, 11));
        views.setOnClickPendingIntent(R.id.widget_rotate_180,
                actionIntent(context, ACTION_ROTATE, 2, 12));
        views.setOnClickPendingIntent(R.id.widget_rotate_270,
                actionIntent(context, ACTION_ROTATE, 3, 13));
        return views;
    }

    private static PendingIntent actionIntent(Context context, String action, int rotation,
                                              int requestCode) {
        Intent intent = new Intent(context, QuickActionsWidgetProvider.class);
        intent.setAction(action);
        if (ACTION_ROTATE.equals(action)) {
            intent.putExtra(EXTRA_ROTATION, rotation);
        }
        return PendingIntent.getBroadcast(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openAppIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, 20, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
