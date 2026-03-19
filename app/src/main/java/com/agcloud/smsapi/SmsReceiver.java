package com.agcloud.smsapi;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.telephony.SmsMessage;
import android.telephony.TelephonyManager;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class SmsReceiver extends BroadcastReceiver {


    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if ("android.provider.Telephony.SMS_RECEIVED".equals(action)
                || "android.provider.Telephony.SMS_DELIVER".equals(action)) {
            handleSmsReceived(context, intent);
        }
    }

    private void handleSmsReceived(Context context, Intent intent) {
        Bundle bundle = intent.getExtras();


        if (bundle != null) {
            String format = bundle.getString("format");
            Object[] pdus = (Object[]) bundle.get("pdus");
            if (pdus != null && pdus.length > 0) {
                // All PDUs in a single broadcast belong to the same multipart message.
                // Concatenate bodies, use sender/timestamp from the first segment.
                SmsMessage[] messages = new SmsMessage[pdus.length];
                for (int i = 0; i < pdus.length; i++) {
                    messages[i] = SmsMessage.createFromPdu((byte[]) pdus[i], format);
                }

                String sender = messages[0].getDisplayOriginatingAddress();
                long timestamp = messages[0].getTimestampMillis();

                StringBuilder bodyBuilder = new StringBuilder();
                for (SmsMessage msg : messages) {
                    bodyBuilder.append(msg.getMessageBody());
                }
                String messageBody = bodyBuilder.toString();

                // Get recipient (device's number)
                String recipient = getDevicePhoneNumber(context);

                // Post to API as a single stitched message
                postMessageToApi(sender, recipient, messageBody, "text", null, timestamp);
            }
        }
    }

    private String getDevicePhoneNumber(Context context) {
        try {
            TelephonyManager telephonyManager = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (telephonyManager != null) {
                return telephonyManager.getLine1Number();
            }
        } catch (SecurityException e) {
            Log.e("SmsReceiver", "Permission denied for reading phone number", e);
        }
        return "";
    }

    private void postMessageToApi(String from, String to, String body, String type, List<Attachment> attachments, long timestamp) {
        new Thread(() -> {
            try {
                URL url = new URL(ApiConfig.API_BASE_URL + ApiConfig.ENDPOINT_RECEIVE);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("Authorization", "Bearer " + ApiConfig.API_KEY);
                conn.setDoOutput(true);

                JSONObject message = new JSONObject();
                message.put("from", from);
                message.put("to", to);
                message.put("body", body);
                message.put("type", type);
                message.put("timestamp", new Date(timestamp).toString());

                if (attachments != null && !attachments.isEmpty()) {
                    JSONArray atts = new JSONArray();
                    for (Attachment att : attachments) {
                        JSONObject attObj = new JSONObject();
                        attObj.put("filename", att.filename);
                        attObj.put("contentType", att.contentType);
                        attObj.put("data", att.data);
                        atts.put(attObj);
                    }
                    message.put("attachments", atts);
                }

                JSONObject metadata = new JSONObject();
                metadata.put("receivedAt", new Date().toString());
                metadata.put("sender", from);
                metadata.put("recipient", to);

                JSONObject payload = new JSONObject();
                payload.put("message", message);
                payload.put("metadata", metadata);

                OutputStream os = conn.getOutputStream();
                os.write(payload.toString().getBytes());
                os.flush();
                os.close();

                int responseCode = conn.getResponseCode();
                Log.d("SmsReceiver", "API response: " + responseCode);

                conn.disconnect();
            } catch (Exception e) {
                Log.e("SmsReceiver", "Error posting to API", e);
            }
        }).start();
    }

    static class Attachment {
        String filename;
        String contentType;
        String data;

        Attachment(String filename, String contentType, String data) {
            this.filename = filename;
            this.contentType = contentType;
            this.data = data;
        }
    }
}