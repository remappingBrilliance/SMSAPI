package com.agcloud.smsapi;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.telephony.SmsManager;
import android.util.Log;

import java.util.ArrayList;

/**
 * Unified message sender for both SMS and MMS messages.
 * Handles messages from the API polling service.
 */
public class MessageSender {

    private static final String TAG = "MessageSender";
    private static final String SMS_SENT_ACTION = "com.agcloud.smsapi.SMS_SENT";
    private static final String SMS_DELIVERED_ACTION = "com.agcloud.smsapi.SMS_DELIVERED";

    private final Context context;
    private final MmsSender mmsSender;

    public interface SendCallback {
        void onSuccess();
        void onFailure(String error);
    }

    public MessageSender(Context context) {
        this.context = context.getApplicationContext();
        this.mmsSender = new MmsSender(context);
    }

    /**
     * Send an SMS message from an OutboundMessage.
     */
    public void sendSmsMessage(OutboundMessage message, SendCallback callback) {
        if (message == null || message.getTo() == null || message.getTo().isEmpty()) {
            if (callback != null) {
                callback.onFailure("Invalid message or recipient");
            }
            return;
        }

        String recipient = message.getTo();
        String body = message.getBody() != null ? message.getBody() : "";

        sendSms(recipient, body, callback);
    }

    /**
     * Send an MMS message from an OutboundMessage.
     */
    public void sendMmsMessage(OutboundMessage message, SendCallback callback) {
        if (message == null || message.getTo() == null || message.getTo().isEmpty()) {
            if (callback != null) {
                callback.onFailure("Invalid message or recipient");
            }
            return;
        }

        // Check for mobile data - MMS requires cellular, not WiFi
        if (!hasMobileData()) {
            Log.w(TAG, "MMS requires mobile data. Currently on WiFi only.");
            if (callback != null) {
                callback.onFailure("MMS requires mobile data connection (not WiFi)");
            }
            return;
        }

        String recipient = message.getTo();
        String body = message.getBody();

        mmsSender.sendMms(recipient, body, message.getAttachments(), new MmsSender.MmsSendCallback() {
            @Override
            public void onSuccess() {
                if (callback != null) {
                    callback.onSuccess();
                }
            }

            @Override
            public void onFailure(String error) {
                if (callback != null) {
                    callback.onFailure(error);
                }
            }
        });
    }

    /**
     * Check if a cellular network is available for MMS.
     * Must check all networks — not just the active one — because when WiFi is connected
     * it becomes the active network even though cellular data is also up.
     * SmsManager.sendMultimediaMessage() routes through cellular automatically.
     */
    private boolean hasMobileData() {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;

        for (Network network : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                Log.d(TAG, "MMS check - cellular network found");
                return true;
            }
        }

        Log.d(TAG, "MMS check - no cellular network available");
        return false;
    }

    /**
     * Send a simple SMS message.
     */
    public void sendSms(String recipient, String text, SendCallback callback) {
        if (recipient == null || recipient.isEmpty()) {
            if (callback != null) {
                callback.onFailure("Recipient is required");
            }
            return;
        }

        if (text == null || text.isEmpty()) {
            if (callback != null) {
                callback.onFailure("Message text is required");
            }
            return;
        }

        try {
            SmsManager smsManager;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                smsManager = context.getSystemService(SmsManager.class);
            } else {
                smsManager = SmsManager.getDefault();
            }

            if (smsManager == null) {
                if (callback != null) {
                    callback.onFailure("SmsManager not available");
                }
                return;
            }

            // Create unique request code
            int requestCode = (int) (System.currentTimeMillis() & 0xFFFFFF);

            // Register broadcast receiver for sent status
            BroadcastReceiver sentReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    try {
                        context.unregisterReceiver(this);
                    } catch (Exception ignored) {
                    }

                    int resultCode = getResultCode();

                    if (resultCode == android.app.Activity.RESULT_OK) {
                        Log.i(TAG, "SMS sent successfully to: " + recipient);
                        if (callback != null) {
                            callback.onSuccess();
                        }
                    } else {
                        String errorMsg = getErrorMessage(resultCode);
                        Log.e(TAG, "SMS send failed: " + errorMsg);
                        if (callback != null) {
                            callback.onFailure(errorMsg);
                        }
                    }
                }
            };

            String sentAction = SMS_SENT_ACTION + "." + requestCode;
            IntentFilter sentFilter = new IntentFilter(sentAction);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(sentReceiver, sentFilter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(sentReceiver, sentFilter);
            }

            Intent sentIntent = new Intent(sentAction);
            sentIntent.setPackage(context.getPackageName());

            PendingIntent sentPI = PendingIntent.getBroadcast(
                    context,
                    requestCode,
                    sentIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            // Check if message needs to be split into multiple parts
            ArrayList<String> parts = smsManager.divideMessage(text);

            if (parts.size() > 1) {
                // Multipart SMS
                ArrayList<PendingIntent> sentIntents = new ArrayList<>();
                sentIntents.add(sentPI);
                for (int i = 1; i < parts.size(); i++) {
                    sentIntents.add(null); // Only track first part
                }

                Log.i(TAG, "Sending multipart SMS (" + parts.size() + " parts) to: " + recipient);
                smsManager.sendMultipartTextMessage(recipient, null, parts, sentIntents, null);
            } else {
                // Single SMS
                Log.i(TAG, "Sending SMS to: " + recipient);
                smsManager.sendTextMessage(recipient, null, text, sentPI, null);
            }

        } catch (Exception e) {
            Log.e(TAG, "Error sending SMS", e);
            if (callback != null) {
                callback.onFailure(e.getMessage());
            }
        }
    }

    /**
     * Get human-readable error message for SMS send result codes.
     */
    private String getErrorMessage(int resultCode) {
        switch (resultCode) {
            case SmsManager.RESULT_ERROR_GENERIC_FAILURE:
                return "Generic failure";
            case SmsManager.RESULT_ERROR_NO_SERVICE:
                return "No service available";
            case SmsManager.RESULT_ERROR_NULL_PDU:
                return "Null PDU";
            case SmsManager.RESULT_ERROR_RADIO_OFF:
                return "Radio off";
            case SmsManager.RESULT_ERROR_LIMIT_EXCEEDED:
                return "SMS limit exceeded";
            case SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED:
                return "Short code not allowed";
            case SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED:
                return "Short code never allowed";
            default:
                return "Unknown error (code: " + resultCode + ")";
        }
    }
}
