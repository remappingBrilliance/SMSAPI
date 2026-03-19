package com.agcloud.smsapi;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Telephony;
import android.util.Log;

import java.util.ArrayList;

/**
 * A transparent trampoline activity that forwards MMS intents to the messaging app.
 * This is needed because Android's Background Activity Launch (BAL) restrictions
 * block PendingIntents from directly launching third-party activities.
 * By having the notification launch this activity first (which is allowed as it's
 * within the same app), we can then launch the messaging app from the foreground context.
 */
public class MmsTrampolineActivity extends Activity {

    private static final String TAG = "MmsTrampolineActivity";

    public static final String EXTRA_RECIPIENT = "extra_recipient";
    public static final String EXTRA_TEXT = "extra_text";
    public static final String EXTRA_ATTACHMENT_URIS = "extra_attachment_uris";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.i(TAG, "=== MmsTrampolineActivity onCreate ===");

        Intent incomingIntent = getIntent();
        if (incomingIntent == null) {
            Log.e(TAG, "No intent received");
            finish();
            return;
        }

        String recipient = incomingIntent.getStringExtra(EXTRA_RECIPIENT);
        String text = incomingIntent.getStringExtra(EXTRA_TEXT);
        ArrayList<Uri> attachmentUris = incomingIntent.getParcelableArrayListExtra(EXTRA_ATTACHMENT_URIS);

        Log.i(TAG, "Recipient: " + recipient);
        Log.i(TAG, "Text: " + (text != null ? text.substring(0, Math.min(30, text.length())) + "..." : "null"));
        Log.i(TAG, "Attachments: " + (attachmentUris != null ? attachmentUris.size() : 0));

        // Get the default SMS app package
        String defaultSmsPackage = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            defaultSmsPackage = Telephony.Sms.getDefaultSmsPackage(this);
        }
        Log.i(TAG, "Default SMS package: " + defaultSmsPackage);

        // Build the intent for the messaging app
        // Use ACTION_SENDTO with smsto: scheme for all cases - this ensures recipient is pre-filled
        // Google Messages ignores the "address" extra when using ACTION_SEND/ACTION_SEND_MULTIPLE
        Intent mmsIntent = new Intent(Intent.ACTION_SENDTO);
        mmsIntent.setData(Uri.parse("smsto:" + (recipient != null ? recipient : "")));

        // Add message body
        if (text != null && !text.isEmpty()) {
            mmsIntent.putExtra("sms_body", text);
        }

        // Add attachments via EXTRA_STREAM - Google Messages supports this with ACTION_SENDTO
        if (attachmentUris != null && !attachmentUris.isEmpty()) {
            if (attachmentUris.size() == 1) {
                mmsIntent.putExtra(Intent.EXTRA_STREAM, attachmentUris.get(0));
            } else {
                mmsIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, attachmentUris);
            }
        }

        // Grant read permission for attachments
        if (attachmentUris != null && !attachmentUris.isEmpty()) {
            mmsIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            // Grant URI permissions to the default SMS app
            if (defaultSmsPackage != null) {
                for (Uri uri : attachmentUris) {
                    try {
                        grantUriPermission(defaultSmsPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        Log.d(TAG, "Granted URI permission for: " + uri);
                    } catch (Exception e) {
                        Log.w(TAG, "Could not grant URI permission: " + e.getMessage());
                    }
                }
            }
        }

        // Set target package
        if (defaultSmsPackage != null) {
            mmsIntent.setPackage(defaultSmsPackage);
        }

        // Launch the messaging app
        try {
            startActivity(mmsIntent);
            Log.i(TAG, "=== MMS intent launched successfully ===");
        } catch (Exception e) {
            Log.e(TAG, "Failed to launch messaging app: " + e.getMessage());

            // Try without package restriction as fallback
            mmsIntent.setPackage(null);
            try {
                startActivity(mmsIntent);
                Log.i(TAG, "=== MMS intent launched (fallback) ===");
            } catch (Exception e2) {
                Log.e(TAG, "Fallback also failed: " + e2.getMessage());
            }
        }

        // Finish this trampoline activity immediately
        finish();
    }
}
