package com.agcloud.smsapi;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Receives WAP Push (MMS notification) broadcasts.
 * Requires a separate component from SmsReceiver so each can declare the correct
 * android:permission (BROADCAST_SMS vs BROADCAST_WAP_PUSH) on the receiver element —
 * which is what the SMS role checker validates.
 *
 * Actual MMS content is handled by the MmsObserver ContentObserver in SmsApplication,
 * so no processing is needed here.
 */
public class WapPushReceiver extends BroadcastReceiver {

    private static final String TAG = "WapPushReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(TAG, "WAP push received: " + intent.getAction());
        // MMS content is handled by SmsApplication.MmsObserver via ContentObserver.
    }
}
