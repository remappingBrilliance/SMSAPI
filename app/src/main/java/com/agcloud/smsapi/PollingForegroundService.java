package com.agcloud.smsapi;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;

/**
 * Foreground service for background API polling (outbound SMS/MMS).
 *
 * Call recording is handled externally: the CallRecordingAccessibilityService
 * auto-taps the Record button in the phone dialer, and CallReceiver picks up
 * the resulting file from MediaStore after the call ends.
 */
public class PollingForegroundService extends Service {

    private static final String TAG = "PollingForegroundSvc";
    private static final String CHANNEL_ID = "sms_api_polling";
    private static final int NOTIFICATION_ID = 1001;

    /** Static handle so CallReceiver can reach this service without binding. */
    private static volatile PollingForegroundService instance;

    private ApiMessageService apiMessageService;

    // -------------------------------------------------------------------------
    // Static accessor
    // -------------------------------------------------------------------------

    public static PollingForegroundService getInstance() {
        return instance;
    }

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Log.i(TAG, "Service onCreate");

        ApiConfig.loadFromSettings(this);
        createNotificationChannel();

        apiMessageService = new ApiMessageService(this);
        apiMessageService.setStatusCallback((messageId, status, errorMessage) -> {
            Log.i(TAG, "Message " + messageId + " status: " + status +
                    (errorMessage != null ? " - " + errorMessage : ""));
            updateNotification("Last: " + status + " (" + messageId + ")");
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "Service onStartCommand");

        startForeground(NOTIFICATION_ID, createNotification("Polling for messages..."),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);

        apiMessageService.startPolling();
        Log.i(TAG, "API polling started with interval: " + ApiConfig.POLL_INTERVAL_MS + "ms");

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "Service onDestroy");
        instance = null;

        if (apiMessageService != null) {
            apiMessageService.shutdown();
        }

        // If polling is still enabled, schedule a restart in 5 seconds.
        // This handles the case where the system stops the service via the
        // Active Apps panel (which calls stopService(), bypassing START_STICKY).
        // SYSTEM_ALERT_WINDOW (granted at setup) exempts us from Android 12+
        // background-FGS-start restrictions in the receiver.
        scheduleRestart();

        super.onDestroy();
    }

    private void scheduleRestart() {
        if (!SettingsManager.getInstance(this).isPollingEnabled()) {
            return;
        }
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        if (am == null) return;

        Intent i = new Intent(this, ServiceRestartReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(
                this, 0, i, PendingIntent.FLAG_IMMUTABLE);
        long triggerAt = SystemClock.elapsedRealtime() + 5_000;

        if (am.canScheduleExactAlarms()) {
            am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
        } else {
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
        }
        Log.i(TAG, "Scheduled service restart in 5s");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // -------------------------------------------------------------------------
    // Notification helpers
    // -------------------------------------------------------------------------

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "SMS API Polling",
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription("Keeps the SMS API polling service running");
        channel.setShowBadge(false);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(channel);
    }

    private Notification createNotification(String contentText) {
        Intent notificationIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("SMS API Service")
                .setContentText(contentText)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void updateNotification(String contentText) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(NOTIFICATION_ID, createNotification(contentText));
    }

    public ApiMessageService getApiMessageService() {
        return apiMessageService;
    }
}
