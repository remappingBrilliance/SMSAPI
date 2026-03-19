package com.agcloud.smsapi;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;


/**
 * Service that polls the API for outbound messages and dispatches them for sending.
 */
public class ApiMessageService {

    private static final String TAG = "ApiMessageService";

    private final Context context;
    private final MessageSender messageSender;
    private final Handler handler;
    private final ExecutorService executor;
    private final AtomicBoolean isRunning;

    private long currentPollInterval;
    private int consecutiveErrors;

    public interface StatusCallback {
        void onStatusUpdate(String messageId, String status, String errorMessage);
    }

    private StatusCallback statusCallback;

    public ApiMessageService(Context context) {
        this.context = context.getApplicationContext();
        this.messageSender = new MessageSender(context);
        this.handler = new Handler(Looper.getMainLooper());
        this.executor = Executors.newSingleThreadExecutor();
        this.isRunning = new AtomicBoolean(false);
        this.currentPollInterval = ApiConfig.POLL_INTERVAL_MS;
        this.consecutiveErrors = 0;
    }

    public void setStatusCallback(StatusCallback callback) {
        this.statusCallback = callback;
    }

    /**
     * Start polling for outbound messages.
     */
    public void startPolling() {
        if (isRunning.compareAndSet(false, true)) {
            Log.i(TAG, "Starting API polling service with interval: " + currentPollInterval + "ms");
            scheduleNextPoll();
        }
    }

    /**
     * Stop polling for outbound messages.
     */
    public void stopPolling() {
        if (isRunning.compareAndSet(true, false)) {
            Log.i(TAG, "Stopping API polling service");
            handler.removeCallbacksAndMessages(null);
        }
    }

    /**
     * Check if the service is currently running.
     */
    public boolean isRunning() {
        return isRunning.get();
    }

    private void scheduleNextPoll() {
        if (!isRunning.get()) {
            return;
        }

        if (!ApiConfig.POLLING_ENABLED) {
            isRunning.set(false);
            Log.i(TAG, "Polling disabled by settings — stopping loop");
            return;
        }

        handler.postDelayed(this::pollForMessages, currentPollInterval);
    }

    private void pollForMessages() {
        if (!isRunning.get()) {
            return;
        }

        executor.execute(() -> {
            // Check network connectivity first
            if (!isNetworkAvailable()) {
                Log.w(TAG, "No network available, skipping poll");
                handler.post(this::scheduleNextPoll);
                return;
            }

            try {
                List<OutboundMessage> messages = fetchOutboundMessages();

                if (messages != null && !messages.isEmpty()) {
                    Log.i(TAG, "Received " + messages.size() + " outbound message(s)");

                    for (OutboundMessage message : messages) {
                        processOutboundMessage(message);
                    }
                }

                // Reset error count on success
                consecutiveErrors = 0;
                currentPollInterval = ApiConfig.POLL_INTERVAL_MS;

            } catch (Exception e) {
                Log.e(TAG, "Error polling for messages: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                if (e.getCause() != null) {
                    Log.e(TAG, "Caused by: " + e.getCause().getClass().getSimpleName() + ": " + e.getCause().getMessage());
                }
                e.printStackTrace();
                handlePollError();
            }

            // Schedule next poll
            handler.post(this::scheduleNextPoll);
        });
    }

    private void handlePollError() {
        consecutiveErrors++;

        // Exponential backoff with max limit
        long backoffInterval = ApiConfig.POLL_INTERVAL_MS * (long) Math.pow(2, Math.min(consecutiveErrors, 5));
        currentPollInterval = Math.min(backoffInterval, ApiConfig.MAX_POLL_INTERVAL_MS);

        Log.w(TAG, "Poll error #" + consecutiveErrors + ", backing off to " + currentPollInterval + "ms");
    }

    /**
     * Check if DNS can resolve the hostname.
     * Returns true if resolution succeeds, false otherwise.
     */
    private boolean canResolveHost(String hostname) {
        // Try system DNS
        try {
            InetAddress[] addresses = InetAddress.getAllByName(hostname);
            if (addresses.length > 0) {
                String ip = addresses[0].getHostAddress();
                Log.d(TAG, "DNS resolved " + hostname + " to " + ip);
                return true;
            }
        } catch (Exception e) {
            Log.w(TAG, "DNS resolution failed for " + hostname + ": " + e.getMessage());
        }
        return false;
    }

    /**
     * Fetch outbound messages from the API.
     */
    private List<OutboundMessage> fetchOutboundMessages() throws Exception {
        // Check DNS resolution first
        if (!canResolveHost(ApiConfig.API_HOST)) {
            throw new Exception("DNS resolution failed for " + ApiConfig.API_HOST);
        }

        String fullUrl = ApiConfig.API_BASE_URL + ApiConfig.ENDPOINT_OUTBOUND;

        Log.i(TAG, "========== API REQUEST ==========");
        Log.i(TAG, "Method: GET");
        Log.i(TAG, "URL: " + fullUrl);

        URL url = new URL(fullUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();

        try {
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + ApiConfig.API_KEY);
            conn.setConnectTimeout(ApiConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(ApiConfig.READ_TIMEOUT_MS);

            // Log request headers
            Log.i(TAG, "--- Request Headers ---");
            Log.i(TAG, "Accept: application/json");
            Log.i(TAG, "Authorization: Bearer " + ApiConfig.API_KEY);
            Log.i(TAG, "Connect-Timeout: " + ApiConfig.CONNECT_TIMEOUT_MS + "ms");
            Log.i(TAG, "Read-Timeout: " + ApiConfig.READ_TIMEOUT_MS + "ms");

            Log.i(TAG, "Connecting...");
            long startTime = System.currentTimeMillis();
            int responseCode = conn.getResponseCode();
            long elapsed = System.currentTimeMillis() - startTime;
            Log.i(TAG, "Response received in " + elapsed + "ms");
            String responseMessage = conn.getResponseMessage();

            Log.i(TAG, "========== API RESPONSE ==========");
            Log.i(TAG, "Status: " + responseCode + " " + responseMessage);

            // Log all response headers
            Log.i(TAG, "--- Response Headers ---");
            for (int i = 0; ; i++) {
                String headerName = conn.getHeaderFieldKey(i);
                String headerValue = conn.getHeaderField(i);
                if (headerName == null && headerValue == null) {
                    break;
                }
                Log.i(TAG, (headerName != null ? headerName : "Status") + ": " + headerValue);
            }

            if (responseCode == HttpURLConnection.HTTP_OK) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder response = new StringBuilder();
                String line;

                while ((line = reader.readLine()) != null) {
                    response.append(line);
                }
                reader.close();

                String responseBody = response.toString();
                Log.i(TAG, "--- Response Body ---");
                Log.i(TAG, responseBody.length() > 1000 ?
                        responseBody.substring(0, 1000) + "... [truncated]" : responseBody);
                Log.i(TAG, "=================================");

                return parseMessagesResponse(responseBody);

            } else if (responseCode == HttpURLConnection.HTTP_NO_CONTENT) {
                // No messages to send - this is normal
                Log.i(TAG, "--- Response Body ---");
                Log.i(TAG, "(empty - 204 No Content)");
                Log.i(TAG, "=================================");
                return new ArrayList<>();

            } else {
                // Read error response body for debugging
                String errorBody = "";
                try {
                    java.io.InputStream errorStream = conn.getErrorStream();
                    if (errorStream != null) {
                        BufferedReader errorReader = new BufferedReader(new InputStreamReader(errorStream));
                        StringBuilder errorResponse = new StringBuilder();
                        String errorLine;
                        while ((errorLine = errorReader.readLine()) != null) {
                            errorResponse.append(errorLine);
                        }
                        errorReader.close();
                        errorBody = errorResponse.toString();
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Could not read error stream: " + e.getMessage());
                }

                Log.i(TAG, "--- Response Body (Error) ---");
                Log.i(TAG, errorBody.isEmpty() ? "(empty)" : errorBody);
                Log.i(TAG, "=================================");

                // Throw exception to trigger backoff for error status codes
                if (responseCode >= 400) {
                    throw new Exception("API error: " + responseCode + " " + responseMessage + " - " + errorBody);
                }

                return new ArrayList<>();
            }

        } finally {
            conn.disconnect();
        }
    }

    /**
     * Parse the JSON response from the API.
     *
     * Expected format:
     * {
     *   "messages": [
     *     {
     *       "id": "unique-message-id",
     *       "to": "+61400000000",
     *       "body": "Message text",
     *       "type": "sms",
     *       "attachments": [
     *         {
     *           "filename": "image.jpg",
     *           "contentType": "image/jpeg",
     *           "data": "base64-encoded-data"
     *         }
     *       ]
     *     }
     *   ]
     * }
     */
    private List<OutboundMessage> parseMessagesResponse(String jsonResponse) throws Exception {
        List<OutboundMessage> messages = new ArrayList<>();
        JSONObject root = new JSONObject(jsonResponse);

        if (!root.has("messages")) {
            return messages;
        }

        JSONArray messagesArray = root.getJSONArray("messages");

        for (int i = 0; i < messagesArray.length(); i++) {
            JSONObject msgObj = messagesArray.getJSONObject(i);

            OutboundMessage message = new OutboundMessage();
            message.setId(msgObj.optString("id", null));
            message.setTo(msgObj.getString("to"));
            message.setBody(msgObj.optString("body", ""));
            message.setType(msgObj.optString("type", "sms"));

            // Parse attachments if present and not null
            if (msgObj.has("attachments") && !msgObj.isNull("attachments")) {
                List<OutboundMessage.Attachment> attachments = new ArrayList<>();
                JSONArray attachmentsArray = msgObj.getJSONArray("attachments");

                for (int j = 0; j < attachmentsArray.length(); j++) {
                    JSONObject attObj = attachmentsArray.getJSONObject(j);

                    OutboundMessage.Attachment attachment = new OutboundMessage.Attachment();
                    attachment.setFilename(attObj.optString("filename", "attachment"));
                    attachment.setContentType(attObj.optString("contentType", "application/octet-stream"));
                    attachment.setData(attObj.optString("data", ""));

                    attachments.add(attachment);
                }

                message.setAttachments(attachments);
            }

            messages.add(message);
        }

        return messages;
    }

    /**
     * Process and send an outbound message.
     */
    private void processOutboundMessage(OutboundMessage message) {
        Log.i(TAG, "Processing message ID: " + message.getId() + " to: " + message.getTo());

        try {
            if (message.isMms()) {
                messageSender.sendMmsMessage(message, new MessageSender.SendCallback() {
                    @Override
                    public void onSuccess() {
                        reportMessageStatus(message.getId(), "sent", null);
                    }

                    @Override
                    public void onFailure(String error) {
                        reportMessageStatus(message.getId(), "failed", error);
                    }
                });
            } else {
                messageSender.sendSmsMessage(message, new MessageSender.SendCallback() {
                    @Override
                    public void onSuccess() {
                        reportMessageStatus(message.getId(), "sent", null);
                    }

                    @Override
                    public void onFailure(String error) {
                        reportMessageStatus(message.getId(), "failed", error);
                    }
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "Error sending message", e);
            reportMessageStatus(message.getId(), "failed", e.getMessage());
        }
    }

    /**
     * Report message status back to the API.
     */
    public void reportMessageStatus(String messageId, String status, String errorMessage) {
        if (messageId == null) {
            Log.w(TAG, "Cannot report status - messageId is null");
            return;
        }

        executor.execute(() -> {
            try {
                String fullUrl = ApiConfig.API_BASE_URL + ApiConfig.ENDPOINT_STATUS;

                Log.i(TAG, "========== STATUS UPDATE REQUEST ==========");
                Log.i(TAG, "Method: POST");
                Log.i(TAG, "URL: " + fullUrl);

                URL url = new URL(fullUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();

                try {
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setRequestProperty("Accept", "application/json");
                    conn.setRequestProperty("Authorization", "Bearer " + ApiConfig.API_KEY);
                    conn.setConnectTimeout(ApiConfig.CONNECT_TIMEOUT_MS);
                    conn.setReadTimeout(ApiConfig.READ_TIMEOUT_MS);
                    conn.setDoOutput(true);

                    JSONObject payload = new JSONObject();
                    payload.put("message_id", messageId);
                    payload.put("status", status);
                    payload.put("timestamp", System.currentTimeMillis());

                    if (errorMessage != null) {
                        payload.put("error", errorMessage);
                    }

                    Log.i(TAG, "--- Request Body ---");
                    Log.i(TAG, payload.toString());

                    OutputStream os = conn.getOutputStream();
                    os.write(payload.toString().getBytes());
                    os.flush();
                    os.close();

                    long startTime = System.currentTimeMillis();
                    int responseCode = conn.getResponseCode();
                    long elapsed = System.currentTimeMillis() - startTime;
                    String responseMessage = conn.getResponseMessage();

                    Log.i(TAG, "========== STATUS UPDATE RESPONSE ==========");
                    Log.i(TAG, "Status: " + responseCode + " " + responseMessage + " (in " + elapsed + "ms)");

                    // Log response headers
                    Log.i(TAG, "--- Response Headers ---");
                    for (int i = 0; ; i++) {
                        String headerName = conn.getHeaderFieldKey(i);
                        String headerValue = conn.getHeaderField(i);
                        if (headerName == null && headerValue == null) {
                            break;
                        }
                        Log.i(TAG, (headerName != null ? headerName : "Status") + ": " + headerValue);
                    }

                    // Read response body
                    String responseBody = "";
                    try {
                        java.io.InputStream is = (responseCode >= 200 && responseCode < 300) ?
                                conn.getInputStream() : conn.getErrorStream();
                        if (is != null) {
                            BufferedReader reader = new BufferedReader(new InputStreamReader(is));
                            StringBuilder sb = new StringBuilder();
                            String line;
                            while ((line = reader.readLine()) != null) {
                                sb.append(line);
                            }
                            reader.close();
                            responseBody = sb.toString();
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "Could not read response body: " + e.getMessage());
                    }

                    Log.i(TAG, "--- Response Body ---");
                    Log.i(TAG, responseBody.isEmpty() ? "(empty)" : responseBody);
                    Log.i(TAG, "============================================");

                } finally {
                    conn.disconnect();
                }

            } catch (Exception e) {
                Log.e(TAG, "Error reporting message status: " + e.getMessage(), e);
            }
        });

        // Notify callback if set
        if (statusCallback != null) {
            handler.post(() -> statusCallback.onStatusUpdate(messageId, status, errorMessage));
        }
    }

    /**
     * Check if network is available and has internet capability.
     */
    private boolean isNetworkAvailable() {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            Log.w(TAG, "ConnectivityManager not available");
            return false;
        }

        Network activeNetwork = cm.getActiveNetwork();
        if (activeNetwork == null) {
            Log.d(TAG, "No active network");
            return false;
        }

        NetworkCapabilities caps = cm.getNetworkCapabilities(activeNetwork);
        if (caps == null) {
            Log.d(TAG, "No network capabilities");
            return false;
        }

        boolean hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        boolean isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean hasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        boolean hasCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);

        Log.d(TAG, "Network status - Internet: " + hasInternet + ", Validated: " + isValidated +
                ", WiFi: " + hasWifi + ", Cellular: " + hasCellular);

        return hasInternet && isValidated;
    }

    /**
     * Shutdown the service and release resources.
     */
    public void shutdown() {
        stopPolling();
        executor.shutdown();
    }
}
