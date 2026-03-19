package com.agcloud.smsapi;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import android.telephony.SmsManager;
import android.util.Log;

/**
 * Handles android.intent.action.RESPOND_VIA_MESSAGE — sent by the system when the user
 * quick-replies to an incoming call from the notification shade.
 *
 * This component is required for the android.app.role.SMS role qualification check.
 * The service must be declared with android:permission="SEND_RESPOND_VIA_MESSAGE" so
 * only the system can invoke it.
 */
public class HeadlessSmsSendService extends Service {

    private static final String TAG = "HeadlessSmsSend";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "android.intent.action.RESPOND_VIA_MESSAGE".equals(intent.getAction())) {
            Uri data = intent.getData();
            String message = intent.getStringExtra(Intent.EXTRA_TEXT);

            if (data != null && message != null && !message.isEmpty()) {
                String recipient = data.getSchemeSpecificPart();
                Log.d(TAG, "Quick-reply SMS to " + recipient);
                try {
                    SmsManager.getDefault().sendTextMessage(recipient, null, message, null, null);
                } catch (Exception e) {
                    Log.e(TAG, "Failed to send quick-reply SMS", e);
                }
            }
        }
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
