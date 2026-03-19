package com.agcloud.smsapi;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Manages persistent storage of API settings using SharedPreferences.
 */
public class SettingsManager {

    private static final String PREFS_NAME = "sms_api_settings";

    // Keys for settings
    private static final String KEY_API_HOST = "api_host";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_POLL_INTERVAL = "poll_interval";
    private static final String KEY_CONNECT_TIMEOUT = "connect_timeout";
    private static final String KEY_READ_TIMEOUT = "read_timeout";
    private static final String KEY_MAX_RETRIES = "max_retries";
    private static final String KEY_ENDPOINT_RECEIVE = "endpoint_receive";
    private static final String KEY_ENDPOINT_OUTBOUND = "endpoint_outbound";
    private static final String KEY_ENDPOINT_STATUS = "endpoint_status";
    private static final String KEY_POLLING_ENABLED = "polling_enabled";
    private static final String KEY_CDR_ENABLED = "cdr_enabled";
    private static final String KEY_CALL_RECORD_CONTENT = "call_record_content";
    private static final String KEY_USE_ACCESSIBILITY_RECORD = "use_accessibility_record";
    private static final String KEY_ENDPOINT_CALL_CDR = "endpoint_call_cdr";
    private static final String KEY_ENDPOINT_CALL_RECORDING = "endpoint_call_recording";

    // Default values — host and key come from secrets.properties via BuildConfig
    private static final String DEFAULT_API_HOST = BuildConfig.DEFAULT_API_HOST;
    private static final String DEFAULT_API_KEY  = BuildConfig.DEFAULT_API_KEY;
    private static final long DEFAULT_POLL_INTERVAL = 5000;
    private static final int DEFAULT_CONNECT_TIMEOUT = 10000;
    private static final int DEFAULT_READ_TIMEOUT = 30000;
    private static final int DEFAULT_MAX_RETRIES = 3;
    private static final String DEFAULT_ENDPOINT_RECEIVE = "/api/v1/public/sms/receive";
    private static final String DEFAULT_ENDPOINT_OUTBOUND = "/api/v1/public/sms/send";
    private static final String DEFAULT_ENDPOINT_STATUS = "/api/v1/public/sms/status";
    private static final boolean DEFAULT_POLLING_ENABLED = true;
    private static final boolean DEFAULT_CDR_ENABLED = false;
    private static final boolean DEFAULT_CALL_RECORD_CONTENT = false;
    private static final boolean DEFAULT_USE_ACCESSIBILITY_RECORD = false;
    private static final String DEFAULT_ENDPOINT_CALL_CDR = "/api/v1/public/call/cdr";
    private static final String DEFAULT_ENDPOINT_CALL_RECORDING = "/api/v1/public/call/recording";

    private final SharedPreferences prefs;

    private static SettingsManager instance;

    private SettingsManager(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized SettingsManager getInstance(Context context) {
        if (instance == null) {
            instance = new SettingsManager(context);
        }
        return instance;
    }

    // API Host — strip any trailing slashes so callers never get "host/" as a hostname
    public String getApiHost() {
        String host = prefs.getString(KEY_API_HOST, DEFAULT_API_HOST);
        while (host != null && host.endsWith("/")) {
            host = host.substring(0, host.length() - 1);
        }
        return host;
    }

    public void setApiHost(String host) {
        prefs.edit().putString(KEY_API_HOST, host).apply();
    }

    // API Base URL (just the scheme + host; endpoints contain the full path)
    public String getApiBaseUrl() {
        return "https://" + getApiHost();
    }

    // API Key
    public String getApiKey() {
        return prefs.getString(KEY_API_KEY, DEFAULT_API_KEY);
    }

    public void setApiKey(String key) {
        prefs.edit().putString(KEY_API_KEY, key).apply();
    }

    // Poll Interval
    public long getPollInterval() {
        return prefs.getLong(KEY_POLL_INTERVAL, DEFAULT_POLL_INTERVAL);
    }

    public void setPollInterval(long interval) {
        // Enforce minimum and maximum bounds
        long bounded = Math.max(ApiConfig.MIN_POLL_INTERVAL_MS,
                               Math.min(interval, ApiConfig.MAX_POLL_INTERVAL_MS));
        prefs.edit().putLong(KEY_POLL_INTERVAL, bounded).apply();
    }

    // Polling enabled
    public boolean isPollingEnabled() {
        return prefs.getBoolean(KEY_POLLING_ENABLED, DEFAULT_POLLING_ENABLED);
    }

    public void setPollingEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_POLLING_ENABLED, enabled).apply();
    }

    // Connect Timeout
    public int getConnectTimeout() {
        return prefs.getInt(KEY_CONNECT_TIMEOUT, DEFAULT_CONNECT_TIMEOUT);
    }

    public void setConnectTimeout(int timeout) {
        prefs.edit().putInt(KEY_CONNECT_TIMEOUT, timeout).apply();
    }

    // Read Timeout
    public int getReadTimeout() {
        return prefs.getInt(KEY_READ_TIMEOUT, DEFAULT_READ_TIMEOUT);
    }

    public void setReadTimeout(int timeout) {
        prefs.edit().putInt(KEY_READ_TIMEOUT, timeout).apply();
    }

    // Max Retries
    public int getMaxRetries() {
        return prefs.getInt(KEY_MAX_RETRIES, DEFAULT_MAX_RETRIES);
    }

    public void setMaxRetries(int retries) {
        prefs.edit().putInt(KEY_MAX_RETRIES, retries).apply();
    }

    // Endpoint: Receive
    public String getEndpointReceive() {
        return prefs.getString(KEY_ENDPOINT_RECEIVE, DEFAULT_ENDPOINT_RECEIVE);
    }

    public void setEndpointReceive(String endpoint) {
        prefs.edit().putString(KEY_ENDPOINT_RECEIVE, endpoint).apply();
    }

    // Endpoint: Outbound
    public String getEndpointOutbound() {
        return prefs.getString(KEY_ENDPOINT_OUTBOUND, DEFAULT_ENDPOINT_OUTBOUND);
    }

    public void setEndpointOutbound(String endpoint) {
        prefs.edit().putString(KEY_ENDPOINT_OUTBOUND, endpoint).apply();
    }

    // Endpoint: Status
    public String getEndpointStatus() {
        return prefs.getString(KEY_ENDPOINT_STATUS, DEFAULT_ENDPOINT_STATUS);
    }

    public void setEndpointStatus(String endpoint) {
        prefs.edit().putString(KEY_ENDPOINT_STATUS, endpoint).apply();
    }

    // Call metadata (CDR) logging enabled
    public boolean isCdrEnabled() {
        return prefs.getBoolean(KEY_CDR_ENABLED, DEFAULT_CDR_ENABLED);
    }

    public void setCdrEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_CDR_ENABLED, enabled).apply();
    }

    // Call audio content recording enabled
    public boolean isCallRecordContent() {
        return prefs.getBoolean(KEY_CALL_RECORD_CONTENT, DEFAULT_CALL_RECORD_CONTENT);
    }

    public void setCallRecordContent(boolean enabled) {
        prefs.edit().putBoolean(KEY_CALL_RECORD_CONTENT, enabled).apply();
    }

    // Use accessibility service to auto-tap Record in the dialer
    public boolean isUseAccessibilityRecord() {
        return prefs.getBoolean(KEY_USE_ACCESSIBILITY_RECORD, DEFAULT_USE_ACCESSIBILITY_RECORD);
    }

    public void setUseAccessibilityRecord(boolean enabled) {
        prefs.edit().putBoolean(KEY_USE_ACCESSIBILITY_RECORD, enabled).apply();
    }

    // Kept for compatibility — same as getApiBaseUrl() since endpoints now contain the full path
    public String getCallApiBaseUrl() {
        return getApiBaseUrl();
    }

    // Endpoint: Call CDR
    public String getEndpointCallCdr() {
        return prefs.getString(KEY_ENDPOINT_CALL_CDR, DEFAULT_ENDPOINT_CALL_CDR);
    }

    public void setEndpointCallCdr(String endpoint) {
        prefs.edit().putString(KEY_ENDPOINT_CALL_CDR, endpoint).apply();
    }

    // Endpoint: Call Recording
    public String getEndpointCallRecording() {
        return prefs.getString(KEY_ENDPOINT_CALL_RECORDING, DEFAULT_ENDPOINT_CALL_RECORDING);
    }

    public void setEndpointCallRecording(String endpoint) {
        prefs.edit().putString(KEY_ENDPOINT_CALL_RECORDING, endpoint).apply();
    }

    // Reset all settings to defaults
    public void resetToDefaults() {
        prefs.edit()
            .putString(KEY_API_HOST, DEFAULT_API_HOST)
            .putString(KEY_API_KEY, DEFAULT_API_KEY)
            .putLong(KEY_POLL_INTERVAL, DEFAULT_POLL_INTERVAL)
            .putBoolean(KEY_POLLING_ENABLED, DEFAULT_POLLING_ENABLED)
            .putInt(KEY_CONNECT_TIMEOUT, DEFAULT_CONNECT_TIMEOUT)
            .putInt(KEY_READ_TIMEOUT, DEFAULT_READ_TIMEOUT)
            .putInt(KEY_MAX_RETRIES, DEFAULT_MAX_RETRIES)
            .putString(KEY_ENDPOINT_RECEIVE, DEFAULT_ENDPOINT_RECEIVE)
            .putString(KEY_ENDPOINT_OUTBOUND, DEFAULT_ENDPOINT_OUTBOUND)
            .putString(KEY_ENDPOINT_STATUS, DEFAULT_ENDPOINT_STATUS)
            .putBoolean(KEY_CDR_ENABLED, DEFAULT_CDR_ENABLED)
            .putBoolean(KEY_CALL_RECORD_CONTENT, DEFAULT_CALL_RECORD_CONTENT)
            .putBoolean(KEY_USE_ACCESSIBILITY_RECORD, DEFAULT_USE_ACCESSIBILITY_RECORD)
            .putString(KEY_ENDPOINT_CALL_CDR, DEFAULT_ENDPOINT_CALL_CDR)
            .putString(KEY_ENDPOINT_CALL_RECORDING, DEFAULT_ENDPOINT_CALL_RECORDING)
            .apply();
    }
}
