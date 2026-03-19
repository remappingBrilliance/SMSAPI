package com.agcloud.smsapi;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.telephony.TelephonyManager;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * HTTP API client for call detail records (CDR) and call recording uploads.
 *
 * CDR endpoint       POST {callApiBaseUrl}/call/cdr      — JSON body
 * Recording endpoint POST {callApiBaseUrl}/call/recording — multipart/form-data
 *                    field "recording" = audio file (m4a)
 *                    field "call"      = JSON string with call metadata
 *
 * Payload structures match the Laravel server validation exactly.
 */
public class CallApiService {

    private static final String TAG = "CallApiService";

    private final Context context;

    public CallApiService(Context context) {
        this.context = context.getApplicationContext();
    }

    // -------------------------------------------------------------------------
    // CDR
    // -------------------------------------------------------------------------

    /**
     * Post a call detail record.
     *
     * @param callId       unique identifier for this call
     * @param state       "ended" or "missed"
     * @param startedAtMs  when the call was first detected (RINGING for inbound, OFFHOOK for outbound)
     * @param answeredAtMs when OFFHOOK occurred (0 for missed calls)
     * @param endedAtMs    when IDLE occurred
     */
    public void postCallCdr(String callId, String phoneNumber, String direction,
                            String state,
                            long startedAtMs, long answeredAtMs, long endedAtMs) {
        new Thread(() -> {
            try {
                String fullUrl = ApiConfig.CALL_API_BASE_URL + ApiConfig.ENDPOINT_CALL_CDR;
                long durationSeconds = (answeredAtMs > 0) ? (endedAtMs - answeredAtMs) / 1000 : 0;

                JSONObject callObj = new JSONObject();
                callObj.put("call_id",         callId);
                callObj.put("state",           state);
                callObj.put("direction",       direction);
                callObj.put("phoneNumber",     phoneNumber != null ? phoneNumber : "unknown");
                callObj.put("startedAt",       startedAtMs);
                callObj.put("answeredAt",      answeredAtMs);
                callObj.put("endedAt",         endedAtMs);
                callObj.put("durationSeconds", durationSeconds);

                JSONObject payload = new JSONObject();
                payload.put("call",   callObj);
                payload.put("device", buildDeviceObject());
                payload.put("loggedAt", isoNow());

                Log.i(TAG, "Posting CDR [" + state + "/" + direction + "] -> " + fullUrl);
                int code = postJson(fullUrl, payload.toString());
                Log.i(TAG, "CDR HTTP " + code);
            } catch (Exception e) {
                Log.e(TAG, "Error posting CDR", e);
            }
        }).start();
    }

    // -------------------------------------------------------------------------
    // Recording
    // -------------------------------------------------------------------------

    /**
     * Upload a call recording as multipart/form-data.
     * The local file is deleted after the upload attempt.
     *
     * @param state       "ended" or "missed"
     * @param startedAtMs  see postCallCdr
     * @param answeredAtMs see postCallCdr
     * @param endedAtMs    see postCallCdr
     * @param recordingFile the recording file to upload (m4a or wav)
     */
    public void postCallRecording(String callId, String phoneNumber, String direction,
                                  String state,
                                  long startedAtMs, long answeredAtMs, long endedAtMs,
                                  File recordingFile) {
        new Thread(() -> {
            try {
                String fullUrl = ApiConfig.CALL_API_BASE_URL + ApiConfig.ENDPOINT_CALL_RECORDING;
                long durationSeconds = (answeredAtMs > 0) ? (endedAtMs - answeredAtMs) / 1000 : 0;

                // "call" field is a JSON string (server does json_decode on it)
                JSONObject callObj = new JSONObject();
                callObj.put("call_id",         callId);
                callObj.put("state",           state);
                callObj.put("direction",       direction);
                callObj.put("phoneNumber",     phoneNumber != null ? phoneNumber : "unknown");
                callObj.put("startedAt",       startedAtMs);
                callObj.put("answeredAt",      answeredAtMs);
                callObj.put("endedAt",         endedAtMs);
                callObj.put("durationSeconds", durationSeconds);
                callObj.put("device",          buildDeviceObject());
                callObj.put("loggedAt",        isoNow());

                Log.i(TAG, "Uploading recording [" + state + "/" + direction + "] "
                        + recordingFile.getName() + " (" + recordingFile.length() + " bytes) -> "
                        + fullUrl);
                int code = postMultipart(fullUrl, recordingFile, callObj.toString());
                Log.i(TAG, "Recording upload HTTP " + code);
            } catch (Exception e) {
                Log.e(TAG, "Error uploading recording", e);
            } finally {
                // Attempt to delete the dialer-owned recording from shared storage.
                // On Android 11+, files created by other apps require user consent —
                // this will log a warning and skip if the system blocks it.
                // Use "Upload Existing Recordings" in the UI to clean up with consent.
                deleteMediaStoreFile(recordingFile);
            }
        }).start();
    }

    // -------------------------------------------------------------------------
    // HTTP helpers
    // -------------------------------------------------------------------------

    private int postJson(String urlString, String jsonBody) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + ApiConfig.API_KEY);
            conn.setConnectTimeout(ApiConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(ApiConfig.READ_TIMEOUT_MS);
            conn.setDoOutput(true);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes("UTF-8"));
            }

            int code = conn.getResponseCode();
            logResponseBody(conn, code);
            return code;
        } catch (Exception e) {
            Log.e(TAG, "JSON POST failed: " + e.getMessage(), e);
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Multipart/form-data upload with a file field ("recording") and a text field ("call"). */
    private int postMultipart(String urlString, File file, String callJson) {
        String boundary = UUID.randomUUID().toString().replace("-", "");
        String CRLF    = "\r\n";
        String DD      = "--";

        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type",  "multipart/form-data; boundary=" + boundary);
            conn.setRequestProperty("Accept",        "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + ApiConfig.API_KEY);
            conn.setConnectTimeout(ApiConfig.CONNECT_TIMEOUT_MS);
            // Allow extra time for file upload
            conn.setReadTimeout(Math.max(ApiConfig.READ_TIMEOUT_MS, 120_000));
            conn.setDoOutput(true);

            try (OutputStream os = conn.getOutputStream()) {
                // --- Part: recording file ---
                write(os, DD + boundary + CRLF);
                write(os, "Content-Disposition: form-data; name=\"recording\"; filename=\""
                        + file.getName() + "\"" + CRLF);
                String mimeType = file.getName().toLowerCase().endsWith(".wav")
                        ? "audio/wav" : "audio/m4a";
                write(os, "Content-Type: " + mimeType + CRLF);
                write(os, CRLF);

                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = fis.read(buf)) != -1) os.write(buf, 0, n);
                }
                write(os, CRLF);

                // --- Part: call JSON string ---
                write(os, DD + boundary + CRLF);
                write(os, "Content-Disposition: form-data; name=\"call\"" + CRLF);
                write(os, "Content-Type: application/json" + CRLF);
                write(os, CRLF);
                os.write(callJson.getBytes("UTF-8"));
                write(os, CRLF);

                // --- Final boundary ---
                write(os, DD + boundary + DD + CRLF);
            }

            int code = conn.getResponseCode();
            logResponseBody(conn, code);
            return code;
        } catch (Exception e) {
            Log.e(TAG, "Multipart POST failed: " + e.getMessage(), e);
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void write(OutputStream os, String s) throws Exception {
        os.write(s.getBytes("UTF-8"));
    }

    private static void logResponseBody(HttpURLConnection conn, int code) {
        try {
            java.io.InputStream is = (code >= 200 && code < 300)
                    ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) return;
            BufferedReader r = new BufferedReader(new InputStreamReader(is));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            Log.d(TAG, "Response: " + sb);
        } catch (Exception ignored) {}
    }

    // -------------------------------------------------------------------------
    // Utilities
    // -------------------------------------------------------------------------

    private static JSONObject buildDeviceObject() throws Exception {
        JSONObject d = new JSONObject();
        d.put("deviceManufacturer", Build.MANUFACTURER);
        d.put("deviceModel",        Build.MODEL);
        d.put("deviceBrand",        Build.BRAND);
        d.put("androidSdkVersion",  Build.VERSION.SDK_INT);
        d.put("androidRelease",     Build.VERSION.RELEASE);
        return d;
    }

    private static String isoNow() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    /**
     * Delete a dialer-created recording from MediaStore.
     * Re-queries by DATA path to find the MediaStore URI, then calls ContentResolver.delete().
     * On Android 11+, files owned by another app will throw SecurityException — logged and skipped.
     * Use MediaStore.createDeleteRequest() from an Activity for user-consented deletion.
     */
    private void deleteMediaStoreFile(File file) {
        if (file == null) return;
        String path = file.getAbsolutePath();
        String[] proj = { MediaStore.Audio.Media._ID };
        String sel = MediaStore.Audio.Media.DATA + " = ?";
        long itemId = -1;
        try (Cursor c = context.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, sel,
                new String[]{ path }, null)) {
            if (c != null && c.moveToFirst()) {
                itemId = c.getLong(0);
            }
        } catch (Exception e) {
            Log.w(TAG, "Error querying MediaStore for " + file.getName() + ": " + e.getMessage());
            return;
        }
        if (itemId < 0) {
            Log.w(TAG, "Not found in MediaStore, cannot delete: " + file.getName());
            return;
        }
        Uri itemUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, itemId);
        try {
            int rows = context.getContentResolver().delete(itemUri, null, null);
            Log.i(TAG, "Deleted from MediaStore: " + rows + " row(s) for " + file.getName());
        } catch (SecurityException e) {
            Log.w(TAG, "Cannot auto-delete " + file.getName()
                    + " (dialer-owned, requires user consent via createDeleteRequest): "
                    + e.getMessage());
        }
    }

    /**
     * Scan MediaStore for audio files in Recordings/CallRecordings and upload each one.
     * CDR is NOT posted separately — the recording endpoint receives embedded metadata
     * with approximate timestamps derived from MediaStore DATE_ADDED and DURATION.
     *
     * @return MediaStore URIs of successfully uploaded files, for use with
     *         MediaStore.createDeleteRequest() to prompt the user for deletion.
     */
    public List<Uri> uploadExistingRecordings() {
        List<Uri> uploaded = new ArrayList<>();
        try {
            Uri collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            String[] proj = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DURATION
            };
            String sel = MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ?";
            try (Cursor c = context.getContentResolver().query(
                    collectionUri, proj, sel, new String[]{ "%CallRecordings%" },
                    MediaStore.Audio.Media.DATE_ADDED + " ASC")) {
                if (c == null) {
                    Log.w(TAG, "uploadExistingRecordings: null cursor from MediaStore");
                    return uploaded;
                }
                while (c.moveToNext()) {
                    long id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID));
                    String path = c.getString(c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA));
                    long dateAddedSec = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED));
                    long durationMs = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION));
                    if (path == null) continue;
                    File file = new File(path);
                    if (!file.exists() || file.length() == 0) continue;

                    Uri itemUri = ContentUris.withAppendedId(collectionUri, id);
                    long startedAtMs = dateAddedSec * 1000L;
                    long endedAtMs = startedAtMs + Math.max(durationMs, 0);

                    JSONObject callObj = new JSONObject();
                    callObj.put("call_id",         UUID.randomUUID().toString());
                    callObj.put("state",           "ended");
                    callObj.put("direction",       "unknown");
                    callObj.put("phoneNumber",     "unknown");
                    callObj.put("startedAt",       startedAtMs);
                    callObj.put("answeredAt",      startedAtMs);
                    callObj.put("endedAt",         endedAtMs);
                    callObj.put("durationSeconds", durationMs / 1000);
                    callObj.put("device",          buildDeviceObject());
                    callObj.put("loggedAt",        isoNow());

                    String url = ApiConfig.CALL_API_BASE_URL + ApiConfig.ENDPOINT_CALL_RECORDING;
                    Log.i(TAG, "Uploading existing recording: " + file.getName()
                            + " (" + file.length() + " bytes)");
                    int code = postMultipart(url, file, callObj.toString());
                    if (code >= 200 && code < 300) {
                        Log.i(TAG, "Uploaded: " + file.getName());
                        uploaded.add(itemUri);
                    } else {
                        Log.w(TAG, "Upload failed HTTP " + code + " for " + file.getName());
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error in uploadExistingRecordings", e);
        }
        return uploaded;
    }
}
