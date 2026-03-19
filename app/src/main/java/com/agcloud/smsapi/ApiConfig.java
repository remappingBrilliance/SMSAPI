package com.agcloud.smsapi;

import android.content.Context;

/**
 * Configuration constants for API communication.
 * Values can be overridden via SettingsManager (SharedPreferences).
 */
public class ApiConfig {

    // Default values loaded from secrets.properties at build time via BuildConfig
    public static final String DEFAULT_API_HOST = BuildConfig.DEFAULT_API_HOST;
    public static final String DEFAULT_API_KEY  = BuildConfig.DEFAULT_API_KEY;
    public static final long DEFAULT_POLL_INTERVAL_MS = 5000;

    // Polling bounds (not configurable)
    public static final long MIN_POLL_INTERVAL_MS = 1000; // 1 second
    public static final long MAX_POLL_INTERVAL_MS = 60000; // 1 minute

    // Default timeouts
    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 10000; // 10 seconds
    public static final int DEFAULT_READ_TIMEOUT_MS = 30000; // 30 seconds

    // Retry configuration
    public static final int DEFAULT_MAX_RETRIES = 3;
    public static final long RETRY_DELAY_MS = 2000; // 2 seconds between retries

    // Default API Endpoints (SMS) — full paths; URL = https://{host}{endpoint}
    public static final String DEFAULT_ENDPOINT_RECEIVE = "/api/v1/public/sms/receive";
    public static final String DEFAULT_ENDPOINT_OUTBOUND = "/api/v1/public/sms/send";
    public static final String DEFAULT_ENDPOINT_STATUS = "/api/v1/public/sms/status";

    // Default API Endpoints (Call)
    public static final String DEFAULT_ENDPOINT_CALL_CDR = "/api/v1/public/call/cdr";
    public static final String DEFAULT_ENDPOINT_CALL_RECORDING = "/api/v1/public/call/recording";

    // Static fields (updated from settings at startup)
    public static String API_HOST = DEFAULT_API_HOST;
    public static String API_BASE_URL = "https://" + API_HOST;
    public static String CALL_API_BASE_URL = API_BASE_URL; // alias — both endpoints carry full path
    public static String API_KEY = DEFAULT_API_KEY;
    public static long POLL_INTERVAL_MS = DEFAULT_POLL_INTERVAL_MS;
    public static int CONNECT_TIMEOUT_MS = DEFAULT_CONNECT_TIMEOUT_MS;
    public static int READ_TIMEOUT_MS = DEFAULT_READ_TIMEOUT_MS;
    public static int MAX_RETRIES = DEFAULT_MAX_RETRIES;
    public static String ENDPOINT_RECEIVE = DEFAULT_ENDPOINT_RECEIVE;
    public static String ENDPOINT_OUTBOUND = DEFAULT_ENDPOINT_OUTBOUND;
    public static String ENDPOINT_STATUS = DEFAULT_ENDPOINT_STATUS;
    public static String ENDPOINT_CALL_CDR = DEFAULT_ENDPOINT_CALL_CDR;
    public static String ENDPOINT_CALL_RECORDING = DEFAULT_ENDPOINT_CALL_RECORDING;
    public static boolean POLLING_ENABLED = true;

    private ApiConfig() {
        // Prevent instantiation
    }

    /**
     * Load settings from SharedPreferences and update static fields.
     * Call this on app startup and after settings changes.
     */
    public static void loadFromSettings(Context context) {
        SettingsManager settings = SettingsManager.getInstance(context);

        API_HOST = settings.getApiHost();
        API_BASE_URL = settings.getApiBaseUrl();
        CALL_API_BASE_URL = settings.getCallApiBaseUrl();
        API_KEY = settings.getApiKey();
        POLL_INTERVAL_MS = settings.getPollInterval();
        CONNECT_TIMEOUT_MS = settings.getConnectTimeout();
        READ_TIMEOUT_MS = settings.getReadTimeout();
        MAX_RETRIES = settings.getMaxRetries();
        ENDPOINT_RECEIVE = settings.getEndpointReceive();
        ENDPOINT_OUTBOUND = settings.getEndpointOutbound();
        ENDPOINT_STATUS = settings.getEndpointStatus();
        ENDPOINT_CALL_CDR = settings.getEndpointCallCdr();
        ENDPOINT_CALL_RECORDING = settings.getEndpointCallRecording();
        POLLING_ENABLED = settings.isPollingEnabled();
    }
}
