package com.agcloud.smsapi;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CallLog;
import android.provider.MediaStore;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.io.File;
import java.util.UUID;

/**
 * BroadcastReceiver for phone call state changes.
 *
 * State machine:
 *   IDLE → RINGING  : incoming call begins  → capture number, record ring time
 *   RINGING → OFFHOOK: call answered         → signal accessibility service to tap Record
 *   IDLE → OFFHOOK  : outgoing call dialled  → signal accessibility service to tap Record
 *   OFFHOOK → IDLE  : call ended ("ended")  → POST CDR; query MediaStore for dialer recording
 *   RINGING → IDLE  : missed call            → POST CDR ("missed"), no recording
 *
 * Call recording flow:
 *   1. CallRecordingAccessibilityService auto-taps Record in the dialer (com.android.dialer)
 *   2. The dialer saves the file to Recordings/CallRecordings/ on shared storage
 *   3. After the call ends + 5s (to let the dialer finish writing), this receiver
 *      queries MediaStore for the new audio file and uploads it via CallApiService.
 *   Requires READ_MEDIA_AUDIO permission and the accessibility service to be enabled.
 */
public class CallReceiver extends BroadcastReceiver {

    private static final String TAG = "CallReceiver";

    // --- Static state (same process, persists across receiver instantiations) ---
    private static volatile String lastState     = TelephonyManager.EXTRA_STATE_IDLE;
    private static volatile String currentCallId  = null;
    private static volatile String callNumber    = null;
    private static volatile String callDirection  = null;
    /** Epoch ms when call first appeared (RINGING or OFFHOOK for outgoing). */
    private static volatile long   callStartedMs  = 0;
    /** Epoch ms when call was answered (OFFHOOK). 0 = not yet answered / missed. */
    private static volatile long   callAnsweredMs = 0;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(intent.getAction())) {
            return;
        }

        String state  = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
        String number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);

        if (state == null) return;

        Log.d(TAG, "Phone state: " + lastState + " -> " + state
                + (number != null ? " number=" + number : ""));

        SettingsManager settings = SettingsManager.getInstance(context);
        boolean cdrEnabled    = settings.isCdrEnabled();
        boolean recordContent = settings.isCallRecordContent();

        if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
            // ── Incoming call arriving ──────────────────────────────────────────
            callNumber    = number;
            callDirection = "inbound";
            callStartedMs = System.currentTimeMillis();
            callAnsweredMs = 0;
            currentCallId = UUID.randomUUID().toString();

        } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
            // ── Call answered / outgoing dialled ───────────────────────────────
            callAnsweredMs = System.currentTimeMillis();

            if (TelephonyManager.EXTRA_STATE_IDLE.equals(lastState)) {
                // Outgoing: IDLE → OFFHOOK
                callDirection = "outbound";
                callNumber    = null;               // resolved from CallLog after call ends
                callStartedMs = callAnsweredMs;     // no separate ring phase for outgoing
                currentCallId = UUID.randomUUID().toString();
            }
            // Incoming answered: RINGING → OFFHOOK — number/direction/startedMs already set

            Log.i(TAG, "Call answered: id=" + currentCallId
                    + " dir=" + callDirection + " num=" + callNumber);

            if (recordContent) {
                // Signal the accessibility service to tap Record in the dialer.
                // If the service isn't enabled, it logs a warning and recording is skipped.
                CallRecordingAccessibilityService.onCallAnswered();
            }

        } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {

            if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(lastState)) {
                // ── Call ended normally ─────────────────────────────────────────
                final String callId       = currentCallId;
                final String direction    = callDirection;
                final long   startedMs    = callStartedMs;
                final long   answeredMs   = callAnsweredMs;
                final long   endedMs      = System.currentTimeMillis();
                final String capturedNum  = callNumber;

                Log.i(TAG, "Call ended: id=" + callId + " dir=" + direction
                        + " dur=" + ((endedMs - answeredMs) / 1000) + "s");

                resetState();

                new Thread(() -> {
                    // Wait for CallLog to be written (outgoing number resolution)
                    try { Thread.sleep(2500); } catch (InterruptedException ignored) {}

                    String resolvedNumber = capturedNum;
                    if (resolvedNumber == null || resolvedNumber.isEmpty()) {
                        resolvedNumber = queryCallLogNumber(context, startedMs);
                    }

                    CallApiService api = new CallApiService(context);

                    if (cdrEnabled) {
                        api.postCallCdr(callId, resolvedNumber, direction,
                                "ended", startedMs, answeredMs, endedMs);
                    }

                    if (recordContent) {
                        // Give the dialer extra time to finish writing the recording file.
                        // Total wait is ~5s (2.5s above + 2.5s here).
                        try { Thread.sleep(2500); } catch (InterruptedException ignored) {}

                        File dialerRecording = queryDialerRecording(context, answeredMs);
                        if (dialerRecording != null) {
                            api.postCallRecording(callId, resolvedNumber, direction,
                                    "ended", startedMs, answeredMs, endedMs, dialerRecording);
                        } else {
                            Log.w(TAG, "Recording enabled but no dialer recording found in MediaStore. " +
                                    "Ensure the accessibility service is enabled and Record was tapped.");
                        }
                    }
                }).start();

            } else if (TelephonyManager.EXTRA_STATE_RINGING.equals(lastState)) {
                // ── Missed call: RINGING → IDLE without OFFHOOK ────────────────
                final String callId     = currentCallId;
                final String direction  = callDirection;   // always "inbound"
                final long   startedMs  = callStartedMs;
                final long   endedMs    = System.currentTimeMillis();
                final String capturedNum = callNumber;

                Log.i(TAG, "Missed call: id=" + callId + " num=" + capturedNum);

                resetState();

                if (cdrEnabled) {
                    new Thread(() -> {
                        // No CallLog delay needed for missed calls (number was in RINGING extra)
                        String resolvedNumber = capturedNum;
                        if (resolvedNumber == null || resolvedNumber.isEmpty()) {
                            try { Thread.sleep(2500); } catch (InterruptedException ignored) {}
                            resolvedNumber = queryCallLogNumber(context, startedMs);
                        }

                        CallApiService api = new CallApiService(context);
                        api.postCallCdr(callId, resolvedNumber, direction,
                                "missed", startedMs, 0L, endedMs);
                    }).start();
                }
                // No recording for missed calls
            }
        }

        lastState = state;
    }

    private static void resetState() {
        currentCallId  = null;
        callNumber     = null;
        callDirection  = null;
        callStartedMs  = 0;
        callAnsweredMs = 0;
    }

    /**
     * Query CallLog for the number of the most recent call near the given start time.
     * Used for outgoing calls (number not available from PHONE_STATE broadcast on API 29+).
     */
    private String queryCallLogNumber(Context context, long startMs) {
        try {
            ContentResolver cr = context.getContentResolver();
            String[] projection = {CallLog.Calls.NUMBER, CallLog.Calls.DATE};
            String   selection  = CallLog.Calls.DATE + " >= ?";
            String[] args       = {String.valueOf(startMs - 10_000)};

            try (Cursor cursor = cr.query(
                    CallLog.Calls.CONTENT_URI, projection,
                    selection, args, CallLog.Calls.DATE + " DESC"
            )) {
                if (cursor != null && cursor.moveToFirst()) {
                    String num = cursor.getString(
                            cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER));
                    Log.d(TAG, "Resolved number from CallLog: " + num);
                    return num;
                }
            }
        } catch (SecurityException e) {
            Log.w(TAG, "READ_CALL_LOG permission denied: " + e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "Error querying CallLog: " + e.getMessage(), e);
        }
        return "unknown";
    }

    /**
     * Query MediaStore for a recording file saved by the dialer in the
     * Recordings/CallRecordings directory at or after the call was answered.
     *
     * Requires READ_MEDIA_AUDIO permission.
     */
    private File queryDialerRecording(Context context, long callAnsweredMs) {
        try {
            Uri uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            String[] projection = {
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DATE_ADDED
            };
            // DATE_ADDED is in seconds; allow 10s before answer time to account for clock skew
            long minDateAdded = (callAnsweredMs / 1000) - 10;
            String selection =
                    MediaStore.Audio.Media.DATE_ADDED + " >= ? AND " +
                    MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ?";
            String[] args = {String.valueOf(minDateAdded), "%CallRecordings%"};

            try (Cursor cursor = context.getContentResolver().query(
                    uri, projection, selection, args,
                    MediaStore.Audio.Media.DATE_ADDED + " DESC"
            )) {
                if (cursor != null && cursor.moveToFirst()) {
                    String path = cursor.getString(
                            cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA));
                    if (path != null) {
                        File file = new File(path);
                        if (file.exists() && file.length() > 0) {
                            Log.i(TAG, "Found dialer recording: " + file.getName()
                                    + " (" + file.length() + " bytes)");
                            return file;
                        }
                    }
                }
            }
        } catch (SecurityException e) {
            Log.w(TAG, "READ_MEDIA_AUDIO permission denied: " + e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "Error querying dialer recording: " + e.getMessage(), e);
        }
        return null;
    }
}
