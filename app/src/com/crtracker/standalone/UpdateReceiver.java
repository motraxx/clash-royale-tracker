package com.crtracker.standalone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Automatically restarts the tracker after an APK update if it was running before. */
public class UpdateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent != null ? intent.getAction() : null;
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!boot && !updated) return;
        boolean wasRunning = context.getSharedPreferences(TrackerService.PREFS, Context.MODE_PRIVATE)
                .getBoolean(TrackerService.KEY_RUNNING, false);
        if (!wasRunning) return;
        try {
            Intent svc = new Intent(context, TrackerService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(svc);
            else context.startService(svc);
        } catch (Exception ignored) {
        }
    }
}
