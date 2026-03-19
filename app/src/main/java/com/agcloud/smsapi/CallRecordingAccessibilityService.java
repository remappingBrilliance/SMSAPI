package com.agcloud.smsapi;

import android.accessibilityservice.AccessibilityService;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Accessibility service that auto-taps the Record button in the phone dialer
 * when a call is answered (requires "call recording" enabled in settings).
 *
 * The user must enable this service once in:
 *   Settings → Accessibility → SMSAPI → Call Recording Assistant
 *
 * After tapping Record, the dialer saves the file to Recordings/CallRecordings/.
 * CallReceiver queries MediaStore for that file after the call ends and uploads it.
 *
 * Restricted to com.android.dialer events only (see accessibility_service_config.xml).
 */
public class CallRecordingAccessibilityService extends AccessibilityService {

    private static final String TAG = "CallRecordingAS";
    /** Stop retrying after this many consecutive failed ACTION_CLICK attempts. */
    private static final int MAX_CLICK_ATTEMPTS = 8;

    /**
     * Set to false by CallReceiver each time a call is answered, so the service
     * will attempt the Record tap again for the next call.
     * Also set to true when MAX_CLICK_ATTEMPTS is exhausted.
     */
    private boolean recordingTapped = false;

    /** Counts consecutive failed ACTION_CLICK attempts. Reset per call in onCallAnswered(). */
    private int clickAttempts = 0;

    /** Static instance so CallReceiver can reset per-call state without binding. */
    static volatile CallRecordingAccessibilityService instance;

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    protected void onServiceConnected() {
        instance = this;
        Log.i(TAG, "Call recording accessibility service connected");
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {}

    // -------------------------------------------------------------------------
    // Accessibility events
    // -------------------------------------------------------------------------

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (recordingTapped) return;
        SettingsManager settings = SettingsManager.getInstance(this);
        if (!settings.isCallRecordContent() || !settings.isUseAccessibilityRecord()) return;

        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return;

        Log.d(TAG, "Window event from " + event.getPackageName()
                + " — " + AccessibilityEvent.eventTypeToString(type));

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        try {
            if (tryClickRecord(root)) {
                recordingTapped = true;
            }
        } finally {
            root.recycle();
        }
    }

    /**
     * Depth-first search for the Record button.
     *
     * Returns true to stop looking — either the click succeeded, or MAX_CLICK_ATTEMPTS
     * consecutive failures have been logged (caller sets recordingTapped = true to give up).
     * Returns false to keep watching — button not yet found, or found but not yet clickable.
     */
    private boolean tryClickRecord(AccessibilityNodeInfo node) {
        if (node == null) return false;

        CharSequence desc = node.getContentDescription();
        CharSequence text = node.getText();

        if (isRecordButton(desc, text)) {
            if (!node.isClickable()) {
                Log.d(TAG, "Found Record button but not yet clickable (desc='" + desc
                        + "' text='" + text + "') — waiting for UI to render");
                return false;
            }
            boolean clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (clicked) {
                Log.i(TAG, "Tapped Record button in dialer");
                return true;
            } else {
                clickAttempts++;
                if (clickAttempts >= MAX_CLICK_ATTEMPTS) {
                    Log.w(TAG, "Giving up on Record button after " + MAX_CLICK_ATTEMPTS
                            + " failed ACTION_CLICK attempts"
                            + " — accessibility actions may be restricted during this call");
                    return true; // stop trying
                }
                Log.w(TAG, "ACTION_CLICK on Record returned false (attempt "
                        + clickAttempts + "/" + MAX_CLICK_ATTEMPTS
                        + ") — may be blocked by in-call accessibility restrictions");
                return false;
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                boolean found = tryClickRecord(child);
                child.recycle();
                if (found) return true;
            }
        }
        return false;
    }

    private boolean isRecordButton(CharSequence desc, CharSequence text) {
        String d = desc != null ? desc.toString().toLowerCase() : "";
        String t = text != null ? text.toString().toLowerCase() : "";
        return (d.contains("record") && !d.contains("stop")) || t.equals("record");
    }

    // -------------------------------------------------------------------------
    // Called by CallReceiver
    // -------------------------------------------------------------------------

    /**
     * Resets the tap flag when a new call is answered, so the service will
     * attempt to tap Record again.
     */
    static void onCallAnswered() {
        CallRecordingAccessibilityService svc = instance;
        if (svc != null) {
            svc.recordingTapped = false;
            svc.clickAttempts = 0;
            Log.d(TAG, "Record tap flag reset for new call");
        } else {
            Log.w(TAG, "Accessibility service not running — Record button will not be auto-tapped. " +
                    "Enable it in Settings → Accessibility → SMSAPI.");
        }
    }
}
