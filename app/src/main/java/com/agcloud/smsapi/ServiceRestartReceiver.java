package com.agcloud.smsapi;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Restarts PollingForegroundService after it is stopped by the system
 * (e.g. the user taps Stop in the Active Apps panel).
 *
 * Scheduled via AlarmManager from PollingForegroundService.onDestroy() when
 * polling is still enabled in settings. SYSTEM_ALERT_WINDOW (granted at setup)
 * exempts the app from Android 12+ background-FGS-start restrictions.
 */
public class ServiceRestartReceiver extends BroadcastReceiver {

    private static final String TAG = "ServiceRestartReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (PollingForegroundService.getInstance() != null) {
            Log.d(TAG, "Service already running, nothing to do");
            return;
        }
        if (!SettingsManager.getInstance(context).isPollingEnabled()) {
            Log.d(TAG, "Polling disabled in settings, not restarting");
            return;
        }
        try {
            context.startForegroundService(new Intent(context, PollingForegroundService.class));
            Log.i(TAG, "Service restarted");
        } catch (Exception e) {
            Log.w(TAG, "Could not restart service: " + e.getMessage());
        }
    }
}
