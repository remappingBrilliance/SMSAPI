package com.agcloud.smsapi;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaRecorder;
import android.os.IBinder;
import android.util.Log;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Foreground service that records call audio using VOICE_COMMUNICATION audio source.
 *
 * Must be a foreground service with type "microphone" (Android 10+/API 30+) to
 * retain microphone access while the app is in the background during a call.
 *
 * Note: On stock Android (Google Pixel), VOICE_COMMUNICATION captures the local
 * microphone only (your voice). On many OEM devices (Samsung, Xiaomi, etc.),
 * both sides of the call may be captured depending on audio routing.
 *
 * Start with ACTION_START + EXTRA_CALL_ID, stop with ACTION_STOP.
 * After stopping, the recording file path is available via {@link #lastRecordingFile}.
 */
public class CallRecordingService extends Service {

    private static final String TAG = "CallRecordingService";
    private static final String CHANNEL_ID = "call_recording_channel";
    private static final int NOTIFICATION_ID = 2001;

    public static final String ACTION_START = "com.agcloud.smsapi.CALL_RECORDING_START";
    public static final String ACTION_STOP  = "com.agcloud.smsapi.CALL_RECORDING_STOP";
    public static final String EXTRA_CALL_ID = "call_id";

    /**
     * The file from the most recent completed recording.
     * Set on successful stop, null if recording failed or not yet stopped.
     * Read by CallReceiver after sending ACTION_STOP.
     */
    public static volatile File lastRecordingFile = null;

    private MediaRecorder recorder;
    private File outputFile;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;

        String action = intent.getAction();

        if (ACTION_START.equals(action)) {
            String callId = intent.getStringExtra(EXTRA_CALL_ID);
            startRecording(callId);
        } else if (ACTION_STOP.equals(action)) {
            stopRecording();
            stopSelf();
        }

        return START_NOT_STICKY;
    }

    private void startRecording(String callId) {
        lastRecordingFile = null;

        createNotificationChannel();

        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Call Recording")
                .setContentText("Recording call in progress")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build();

        // API 34+ requires the foreground service type to be specified at runtime
        startForeground(NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);

        try {
            File dir = new File(getFilesDir(), "call_recordings");
            if (!dir.exists() && !dir.mkdirs()) {
                Log.e(TAG, "Failed to create recordings directory");
                stopSelf();
                return;
            }

            String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                    .format(new Date());
            outputFile = new File(dir, "call_" + timestamp + ".m4a");

            recorder = new MediaRecorder(this);
            recorder.setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(16000);
            recorder.setAudioEncodingBitRate(32000);
            recorder.setOutputFile(outputFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();

            Log.i(TAG, "Recording started: " + outputFile.getName()
                    + " callId=" + callId);
        } catch (Exception e) {
            Log.e(TAG, "Failed to start recording: " + e.getMessage(), e);
            releaseRecorder();
            stopSelf();
        }
    }

    private void stopRecording() {
        if (recorder == null) return;

        try {
            recorder.stop();
            recorder.release();
            recorder = null;

            if (outputFile != null && outputFile.exists() && outputFile.length() > 0) {
                lastRecordingFile = outputFile;
                Log.i(TAG, "Recording saved: " + outputFile.getName()
                        + " (" + outputFile.length() + " bytes)");
            } else {
                Log.w(TAG, "Recording file missing or empty after stop");
                lastRecordingFile = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error stopping recorder: " + e.getMessage(), e);
            lastRecordingFile = null;
            releaseRecorder();
        }
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try { recorder.reset(); } catch (Exception ignored) {}
            try { recorder.release(); } catch (Exception ignored) {}
            recorder = null;
        }
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Call Recording",
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription("Active call recording");
        channel.setShowBadge(false);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.createNotificationChannel(channel);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        releaseRecorder();
    }
}
