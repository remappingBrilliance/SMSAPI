package com.agcloud.smsapi;

import android.app.Application;
import android.content.ContentResolver;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.util.Log;
import android.database.Cursor;
import android.telephony.TelephonyManager;
import android.content.Context;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Date;
import android.util.Base64;
import android.os.Looper;
import android.content.Intent;
import android.os.Build;

public class SmsApplication extends Application {

    private static final String TAG = "SmsApplication";

    @Override
    public void onCreate() {
        super.onCreate();

        // Load settings from SharedPreferences
        ApiConfig.loadFromSettings(this);

        // Register observer for incoming MMS only
        ContentResolver contentResolver = getContentResolver();
        Uri mmsUri = Uri.parse("content://mms");
        contentResolver.registerContentObserver(mmsUri, true, new MmsObserver(new Handler()));

        // Start the foreground polling service for outbound messages
        startPollingForegroundService();
    }

    /**
     * Start the foreground polling service for reliable background operation.
     * Catches ForegroundServiceStartNotAllowedException so that a background
     * process restart (e.g. after a crash) does not enter a fatal crash loop.
     * The service will be started the next time the user opens the app.
     */
    void startPollingForegroundService() {
        Intent serviceIntent = new Intent(this, PollingForegroundService.class);
        try {
            startForegroundService(serviceIntent);
            Log.i(TAG, "Foreground polling service started");
        } catch (Exception e) {
            // ForegroundServiceStartNotAllowedException (API 31+) is thrown when the
            // app has no foreground-service allowance (background cold-start, exhausted
            // time budget, etc.).  Log and swallow — the service will be started when
            // the user next opens the app via MainActivity.
            Log.w(TAG, "Could not start foreground service (background start not allowed): " + e.getMessage());
        }
    }

    /**
     * Stop the foreground polling service.
     */
    public void stopPollingForegroundService() {
        Intent serviceIntent = new Intent(this, PollingForegroundService.class);
        stopService(serviceIntent);
        Log.i(TAG, "Foreground polling service stopped");
    }

    @Override
    public void onTerminate() {
        super.onTerminate();
        stopPollingForegroundService();
    }

    private class MmsObserver extends ContentObserver {

        public MmsObserver(Handler handler) {
            super(handler);
        }

        @Override
        public void onChange(boolean selfChange, Uri uri) {
            super.onChange(selfChange, uri);
            Log.d("SmsApplication", "MMS onChange triggered for URI: " + uri);

            if (uri != null && uri.toString().startsWith("content://mms/")) {
                // Add a delay to allow MMS parts to be fully written
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    processMmsMessage(uri);
                }, 1000); // 1 second delay
            }
        }

        private void processMmsMessage(Uri uri) {
            ContentResolver cr = getContentResolver();
            String[] projection = {"_id", "date", "msg_box", "sub", "ct_t", "m_type"};

            Log.d("SmsApplication", "Processing MMS at URI: " + uri);

            try (Cursor cursor = cr.query(uri, projection, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    // Log all columns
                    String[] columnNames = cursor.getColumnNames();
                    Log.d("SmsApplication", "MMS columns: " + java.util.Arrays.toString(columnNames));
                    for (String col : columnNames) {
                        Log.d("SmsApplication", "  " + col + " = " +
                                cursor.getString(cursor.getColumnIndex(col)));
                    }

                    int msgBox = cursor.getInt(cursor.getColumnIndex("msg_box"));
                    long id = cursor.getLong(cursor.getColumnIndex("_id"));
                    long date = cursor.getLong(cursor.getColumnIndex("date")) * 1000;

                    Log.d("SmsApplication", "MMS msgBox=" + msgBox + ", id=" + id + ", date=" + date);

                    if (msgBox == 1) { // inbox - only process incoming MMS
                        String sender = getMmsSender(cr, id);
                        String recipient = getDevicePhoneNumber(SmsApplication.this);
                        List<Attachment> attachments = new ArrayList<>();
                        String body = getMmsParts(cr, id, attachments);

                        Log.d("SmsApplication", "Posting incoming MMS - sender:" + sender +
                                ", body:" + body + ", attachments:" + attachments.size());
                        postMessageToApi(sender, recipient, body, "mms", attachments, date);
                    }
                    // Sent MMS (msgBox == 2) are no longer posted to API
                }
            } catch (Exception e) {
                Log.e("SmsApplication", "Error processing MMS", e);
            }
        }

        private String getMmsSender(ContentResolver cr, long msgId) {
            Uri addrUri = Uri.parse("content://mms/" + msgId + "/addr");
            try (Cursor cursor = cr.query(addrUri, new String[]{"address"}, "type=137", null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    return cursor.getString(cursor.getColumnIndex("address"));
                }
            }
            return "unknown";
        }

        private String getMmsParts(ContentResolver cr, long msgId, List<Attachment> attachments) {
            Uri partUri = Uri.parse("content://mms/" + msgId + "/part");
            String body = "";

            Log.d("SmsApplication", "=== Starting getMmsParts for msgId: " + msgId + " ===");

            try (Cursor cursor = cr.query(partUri, null, null, null, null)) {
                if (cursor == null) {
                    Log.e("SmsApplication", "Cursor is NULL for partUri: " + partUri);
                    return body;
                }

                Log.d("SmsApplication", "Found " + cursor.getCount() + " parts");

                // Log all available columns for debugging
                String[] columnNames = cursor.getColumnNames();
                Log.d("SmsApplication", "Available columns: " + java.util.Arrays.toString(columnNames));

                int partIndex = 0;
                while (cursor.moveToNext()) {
                    partIndex++;
                    Log.d("SmsApplication", "--- Processing part " + partIndex + " ---");

                    // Log all column values for this part
                    for (String columnName : columnNames) {
                        int columnIndex = cursor.getColumnIndex(columnName);
                        String value = cursor.getString(columnIndex);
                        Log.d("SmsApplication", "  " + columnName + " = " + value);
                    }

                    String partId = cursor.getString(cursor.getColumnIndex("_id"));
                    String ct = cursor.getString(cursor.getColumnIndex("ct"));
                    String text = cursor.getString(cursor.getColumnIndex("text"));
                    String dataPath = cursor.getString(cursor.getColumnIndex("_data"));
                    String filename = cursor.getString(cursor.getColumnIndex("cl"));

                    Log.d("SmsApplication", "Part ID: " + partId + ", ContentType: " + ct +
                            ", Text: " + text + ", DataPath: " + dataPath + ", Filename: " + filename);

                    // Handle text parts
                    if (ct != null && ct.startsWith("text/")) {
                        if (text != null && !text.isEmpty()) {
                            body = text;
                            Log.d("SmsApplication", "Found text body: " + body);
                        }
                    }
                    // Handle media parts (images, video, audio)
                    else if (ct != null && !ct.equals("application/smil")) {
                        Log.d("SmsApplication", "Attempting to read media part: " + ct);

                        // Try multiple URIs to read the data
                        Uri dataUri = null;
                        byte[] partData = null;

                        // Method 1: Try using the part ID directly
                        dataUri = Uri.parse("content://mms/part/" + partId);
                        Log.d("SmsApplication", "Trying URI: " + dataUri);

                        try (InputStream is = cr.openInputStream(dataUri)) {
                            if (is != null) {
                                Log.d("SmsApplication", "Successfully opened InputStream");
                                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                                byte[] buffer = new byte[1024];
                                int len;
                                int totalBytes = 0;

                                while ((len = is.read(buffer)) != -1) {
                                    baos.write(buffer, 0, len);
                                    totalBytes += len;
                                }

                                partData = baos.toByteArray();
                                Log.d("SmsApplication", "Read " + totalBytes + " bytes from part");

                                if (partData.length > 0) {
                                    String base64Data = Base64.encodeToString(partData, Base64.DEFAULT);
                                    attachments.add(new Attachment(
                                            filename != null ? filename : "attachment_" + partId,
                                            ct,
                                            base64Data
                                    ));
                                    Log.d("SmsApplication", "Successfully added attachment: " +
                                            (filename != null ? filename : "attachment_" + partId) +
                                            " (" + partData.length + " bytes)");
                                } else {
                                    Log.w("SmsApplication", "Part data is empty!");
                                }
                            } else {
                                Log.e("SmsApplication", "InputStream is NULL!");
                            }
                        } catch (Exception e) {
                            Log.e("SmsApplication", "Error reading part with direct URI: " + e.getMessage(), e);
                        }

                        // Method 2: If direct read failed and _data exists, try that path
                        if (partData == null && dataPath != null) {
                            Log.d("SmsApplication", "Trying _data path: " + dataPath);
                            try (InputStream is = cr.openInputStream(Uri.parse(dataPath))) {
                                if (is != null) {
                                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                                    byte[] buffer = new byte[1024];
                                    int len;
                                    while ((len = is.read(buffer)) != -1) {
                                        baos.write(buffer, 0, len);
                                    }
                                    partData = baos.toByteArray();
                                    Log.d("SmsApplication", "Read " + partData.length + " bytes from _data path");
                                }
                            } catch (Exception e) {
                                Log.e("SmsApplication", "Error reading from _data path: " + e.getMessage(), e);
                            }
                        }

                        if (partData == null || partData.length == 0) {
                            Log.e("SmsApplication", "Failed to read any data for part " + partId +
                                    " with content type " + ct);
                        }
                    }
                }
            } catch (Exception e) {
                Log.e("SmsApplication", "Error in getMmsParts", e);
            }

            Log.d("SmsApplication", "=== Finished getMmsParts. Body: " + body +
                    ", Attachments: " + attachments.size() + " ===");
            return body;
        }
    }
    private String getDevicePhoneNumber(Context context) {
        try {
            TelephonyManager telephonyManager = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (telephonyManager != null) {
                return telephonyManager.getLine1Number();
            }
        } catch (SecurityException e) {
            Log.e("SmsApplication", "Permission denied for reading phone number", e);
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
                conn.setConnectTimeout(ApiConfig.CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(ApiConfig.READ_TIMEOUT_MS);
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
                Log.d("SmsApplication", "API response: " + responseCode);

                conn.disconnect();
            } catch (Exception e) {
                Log.e("SmsApplication", "Error posting to API", e);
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