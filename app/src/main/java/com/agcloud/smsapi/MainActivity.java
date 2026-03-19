package com.agcloud.smsapi;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.role.RoleManager;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.provider.Telephony;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int PERMISSION_REQUEST_CODE = 1001;
    private static final int REQUEST_DEFAULT_SMS_APP = 1002;
    private static final int REQUEST_OVERLAY_PERMISSION = 1003;
    private static final int REQUEST_DELETE_RECORDINGS = 1004;

    // Default SMS App views
    private TextView defaultSmsStatus;
    private TextView mmsModeStatus;
    private Button btnSetDefaultSms;

    // Permission status views
    private TextView permissionSms;
    private TextView permissionPhone;
    private TextView permissionInternet;
    private TextView permissionNotifications;
    private TextView permissionCallLog;
    private TextView permissionMediaAudio;
    private TextView permissionOverlay;
    private TextView accessibilityServiceStatus;

    // API Settings inputs
    private EditText editApiHost;
    private EditText editApiKey;
    private EditText editPollInterval;

    // Timeout Settings inputs
    private EditText editConnectTimeout;
    private EditText editReadTimeout;
    private EditText editMaxRetries;

    // Endpoint Settings inputs
    private EditText editEndpointReceive;
    private EditText editEndpointOutbound;
    private EditText editEndpointStatus;
    private EditText editEndpointCallCdr;
    private EditText editEndpointCallRecording;

    // Polling
    private CheckBox checkPollingEnabled;

    // Call logging checkboxes
    private CheckBox checkCdrEnabled;
    private CheckBox checkCallRecordContent;
    private CheckBox checkUseAccessibilityRecord;

    // Call recording manual upload
    private Button btnUploadExisting;

    // Status
    private TextView statusText;

    private SettingsManager settingsManager;
    private ExecutorService executor;
    private Handler mainHandler;

    // Required permissions
    private static final String[] REQUIRED_PERMISSIONS = {
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.READ_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_PHONE_NUMBERS,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_MEDIA_AUDIO,
        Manifest.permission.POST_NOTIFICATIONS
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        settingsManager = SettingsManager.getInstance(this);
        executor = Executors.newSingleThreadExecutor();
        mainHandler = new Handler(Looper.getMainLooper());

        initViews();
        loadCurrentSettings();
        checkPermissions();
        checkDefaultSmsApp();
    }

    private void initViews() {
        // Default SMS App views
        defaultSmsStatus = findViewById(R.id.default_sms_status);
        mmsModeStatus = findViewById(R.id.mms_mode_status);
        btnSetDefaultSms = findViewById(R.id.btn_set_default_sms);
        btnSetDefaultSms.setOnClickListener(v -> requestDefaultSmsApp());

        // Permission views
        permissionSms = findViewById(R.id.permission_sms);
        permissionPhone = findViewById(R.id.permission_phone);
        permissionInternet = findViewById(R.id.permission_internet);
        permissionNotifications = findViewById(R.id.permission_notifications);
        permissionCallLog = findViewById(R.id.permission_call_log);
        permissionMediaAudio = findViewById(R.id.permission_record_audio);
        permissionOverlay = findViewById(R.id.permission_overlay);
        accessibilityServiceStatus = findViewById(R.id.accessibility_service_status);

        // API Settings
        editApiHost = findViewById(R.id.edit_api_host);
        editApiKey = findViewById(R.id.edit_api_key);
        checkPollingEnabled = findViewById(R.id.check_polling_enabled);
        editPollInterval = findViewById(R.id.edit_poll_interval);

        // Timeout Settings
        editConnectTimeout = findViewById(R.id.edit_connect_timeout);
        editReadTimeout = findViewById(R.id.edit_read_timeout);
        editMaxRetries = findViewById(R.id.edit_max_retries);

        // Endpoint Settings
        editEndpointReceive = findViewById(R.id.edit_endpoint_receive);
        editEndpointOutbound = findViewById(R.id.edit_endpoint_outbound);
        editEndpointStatus = findViewById(R.id.edit_endpoint_status);
        editEndpointCallCdr = findViewById(R.id.edit_endpoint_call_cdr);
        editEndpointCallRecording = findViewById(R.id.edit_endpoint_call_recording);

        // Call logging checkboxes
        checkCdrEnabled = findViewById(R.id.check_cdr_enabled);
        checkCallRecordContent = findViewById(R.id.check_call_record_content);
        checkUseAccessibilityRecord = findViewById(R.id.check_use_accessibility_record);

        // Status
        statusText = findViewById(R.id.status_text);

        // Buttons
        Button btnRequestPermissions = findViewById(R.id.btn_request_permissions);
        btnRequestPermissions.setOnClickListener(v -> requestRequiredPermissions());

        Button btnGrantOverlay = findViewById(R.id.btn_grant_overlay);
        btnGrantOverlay.setOnClickListener(v -> requestOverlayPermission());

        Button btnSave = findViewById(R.id.btn_save);
        btnSave.setOnClickListener(v -> saveSettings());

        Button btnReset = findViewById(R.id.btn_reset);
        btnReset.setOnClickListener(v -> resetToDefaults());

        Button btnTestConnection = findViewById(R.id.btn_test_connection);
        btnTestConnection.setOnClickListener(v -> testApiConnection());

        btnUploadExisting = findViewById(R.id.btn_upload_existing_recordings);
        btnUploadExisting.setOnClickListener(v -> uploadExistingRecordings());
    }

    private void loadCurrentSettings() {
        editApiHost.setText(settingsManager.getApiHost());
        editApiKey.setText(settingsManager.getApiKey());
        checkPollingEnabled.setChecked(settingsManager.isPollingEnabled());
        editPollInterval.setText(String.valueOf(settingsManager.getPollInterval() / 1000));
        editConnectTimeout.setText(String.valueOf(settingsManager.getConnectTimeout()));
        editReadTimeout.setText(String.valueOf(settingsManager.getReadTimeout()));
        editMaxRetries.setText(String.valueOf(settingsManager.getMaxRetries()));
        editEndpointReceive.setText(settingsManager.getEndpointReceive());
        editEndpointOutbound.setText(settingsManager.getEndpointOutbound());
        editEndpointStatus.setText(settingsManager.getEndpointStatus());
        editEndpointCallCdr.setText(settingsManager.getEndpointCallCdr());
        editEndpointCallRecording.setText(settingsManager.getEndpointCallRecording());
        checkCdrEnabled.setChecked(settingsManager.isCdrEnabled());
        checkCallRecordContent.setChecked(settingsManager.isCallRecordContent());
        checkUseAccessibilityRecord.setChecked(settingsManager.isUseAccessibilityRecord());
    }

    private void checkPermissions() {
        // SMS permissions (RECEIVE_SMS, READ_SMS, SEND_SMS)
        boolean hasSmsReceive = ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED;
        boolean hasSmsRead = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        boolean hasSmsSend = ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED;

        if (hasSmsReceive && hasSmsRead && hasSmsSend) {
            permissionSms.setText("SMS: Granted (Receive, Read, Send)");
            permissionSms.setTextColor(0xFF4CAF50); // Green
        } else {
            StringBuilder status = new StringBuilder("SMS: ");
            List<String> missing = new ArrayList<>();
            if (!hasSmsReceive) missing.add("Receive");
            if (!hasSmsRead) missing.add("Read");
            if (!hasSmsSend) missing.add("Send");
            status.append("Missing: ").append(String.join(", ", missing));
            permissionSms.setText(status.toString());
            permissionSms.setTextColor(0xFFF44336); // Red
        }

        // Phone state permission
        boolean hasPhoneState = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
        if (hasPhoneState) {
            permissionPhone.setText("Phone State: Granted");
            permissionPhone.setTextColor(0xFF4CAF50);
        } else {
            permissionPhone.setText("Phone State: Not Granted");
            permissionPhone.setTextColor(0xFFF44336);
        }

        // Internet permission (always granted via manifest)
        permissionInternet.setText("Internet: Granted (manifest)");
        permissionInternet.setTextColor(0xFF4CAF50);

        // Post Notifications permission (runtime, required on API 33+)
        boolean hasNotifications = ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        if (hasNotifications) {
            permissionNotifications.setText("Notifications: Granted");
            permissionNotifications.setTextColor(0xFF4CAF50);
        } else {
            permissionNotifications.setText("Notifications: Not Granted (required for service notification)");
            permissionNotifications.setTextColor(0xFFF44336);
        }

        // Read Call Log permission
        boolean hasCallLog = ContextCompat.checkSelfPermission(this,
                Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED;
        if (hasCallLog) {
            permissionCallLog.setText("Call Log: Granted");
            permissionCallLog.setTextColor(0xFF4CAF50);
        } else {
            permissionCallLog.setText("Call Log: Not Granted (required for CDR)");
            permissionCallLog.setTextColor(0xFFF44336);
        }

        // Read Media Audio permission (needed to access dialer's recording file)
        boolean hasMediaAudio = ContextCompat.checkSelfPermission(this,
                Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (hasMediaAudio) {
            permissionMediaAudio.setText("Read Media Audio: Granted");
            permissionMediaAudio.setTextColor(0xFF4CAF50);
        } else {
            permissionMediaAudio.setText("Read Media Audio: Not Granted (required to upload recordings)");
            permissionMediaAudio.setTextColor(0xFFF44336);
        }

        // Draw over other apps (SYSTEM_ALERT_WINDOW) — keeps service process alive during calls
        boolean hasOverlay = Settings.canDrawOverlays(this);
        if (hasOverlay) {
            permissionOverlay.setText("Draw Over Apps: Granted");
            permissionOverlay.setTextColor(0xFF4CAF50);
        } else {
            permissionOverlay.setText("Draw Over Apps: Not Granted (tap Grant Overlay to enable)");
            permissionOverlay.setTextColor(0xFFF44336);
        }

        // Accessibility service status
        boolean accessibilityEnabled = isCallRecordingAccessibilityEnabled();
        if (accessibilityEnabled) {
            accessibilityServiceStatus.setText("Call Recording Assistant: Enabled");
            accessibilityServiceStatus.setTextColor(0xFF4CAF50);
        } else {
            accessibilityServiceStatus.setText(
                    "Call Recording Assistant: Disabled — enable in Settings → Accessibility → SMSAPI");
            accessibilityServiceStatus.setTextColor(0xFFFF9800); // Orange (not a hard error)
        }
    }

    private boolean isCallRecordingAccessibilityEnabled() {
        AccessibilityManager am = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        if (am == null) return false;
        String serviceId = getPackageName() + "/" + CallRecordingAccessibilityService.class.getName();
        for (AccessibilityServiceInfo info :
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (serviceId.equals(info.getId())) return true;
        }
        return false;
    }

    private void requestRequiredPermissions() {
        List<String> permissionsNeeded = new ArrayList<>();

        for (String permission : REQUIRED_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(permission);
            }
        }

        if (permissionsNeeded.isEmpty()) {
            Toast.makeText(this, "All permissions already granted", Toast.LENGTH_SHORT).show();
            return;
        }

        ActivityCompat.requestPermissions(this,
            permissionsNeeded.toArray(new String[0]),
            PERMISSION_REQUEST_CODE);
    }

    private void requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission already granted", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + getPackageName()));
        startActivityForResult(intent, REQUEST_OVERLAY_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == PERMISSION_REQUEST_CODE) {
            checkPermissions();

            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }

            if (allGranted) {
                Toast.makeText(this, "All permissions granted", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Some permissions denied", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Refresh permission status and accessibility service state whenever the
        // activity comes to the foreground (e.g. returning from Accessibility settings).
        checkPermissions();
        checkDefaultSmsApp();
        // Restart the polling service if it failed to start during a background
        // process restart (ForegroundServiceStartNotAllowedException was swallowed
        // in SmsApplication). Opening the app gives us a foreground-start allowance.
        if (PollingForegroundService.getInstance() == null) {
            ((SmsApplication) getApplication()).startPollingForegroundService();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_DEFAULT_SMS_APP) {
            // Re-check the status after user returns from the settings
            checkDefaultSmsApp();
        } else if (requestCode == REQUEST_OVERLAY_PERMISSION) {
            checkPermissions();
        } else if (requestCode == REQUEST_DELETE_RECORDINGS) {
            if (resultCode == RESULT_OK) {
                statusText.setText("Recordings uploaded and deleted");
                statusText.setTextColor(0xFF4CAF50);
            } else {
                statusText.setText("Recordings uploaded (local copies kept)");
                statusText.setTextColor(0xFF9E9E9E);
            }
        }
    }

    private void checkDefaultSmsApp() {
        boolean isDefault = isDefaultSmsApp();

        if (isDefault) {
            defaultSmsStatus.setText("Default SMS App: Yes (this app)");
            defaultSmsStatus.setTextColor(0xFF4CAF50); // Green
            mmsModeStatus.setText("MMS Mode: Direct send (background)");
            mmsModeStatus.setTextColor(0xFF4CAF50);
            btnSetDefaultSms.setText("Change Default App");
        } else {
            String currentDefault = getCurrentDefaultSmsAppName();
            defaultSmsStatus.setText("Default SMS App: " + currentDefault);
            defaultSmsStatus.setTextColor(0xFFFF9800); // Orange
            mmsModeStatus.setText("MMS Mode: Via messaging app (user must tap send)");
            mmsModeStatus.setTextColor(0xFFFF9800);
            btnSetDefaultSms.setText("Set as Default SMS App");
        }
    }

    private boolean isDefaultSmsApp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            String defaultSmsPackage = Telephony.Sms.getDefaultSmsPackage(this);
            return getPackageName().equals(defaultSmsPackage);
        }
        return false;
    }

    private String getCurrentDefaultSmsAppName() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            String defaultPackage = Telephony.Sms.getDefaultSmsPackage(this);
            if (defaultPackage != null) {
                try {
                    return getPackageManager().getApplicationLabel(
                            getPackageManager().getApplicationInfo(defaultPackage, 0)
                    ).toString();
                } catch (PackageManager.NameNotFoundException e) {
                    return defaultPackage;
                }
            }
        }
        return "Unknown";
    }

    private void requestDefaultSmsApp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ uses RoleManager
            RoleManager roleManager = getSystemService(RoleManager.class);
            if (roleManager == null) {
                Toast.makeText(this, "RoleManager unavailable", Toast.LENGTH_LONG).show();
            } else if (!roleManager.isRoleAvailable(RoleManager.ROLE_SMS)) {
                Toast.makeText(this, "SMS role not available on this device", Toast.LENGTH_LONG).show();
            } else {
                Intent intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS);
                startActivityForResult(intent, REQUEST_DEFAULT_SMS_APP);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            // Android 4.4 - 9 uses Telephony intent
            Intent intent = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT);
            intent.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, getPackageName());
            startActivityForResult(intent, REQUEST_DEFAULT_SMS_APP);
        } else {
            Toast.makeText(this, "Default SMS app not supported on this Android version", Toast.LENGTH_SHORT).show();
        }
    }

    private void saveSettings() {
        try {
            // Validate and save API settings
            String apiHost = editApiHost.getText().toString().trim();
            if (apiHost.isEmpty()) {
                Toast.makeText(this, "API Host cannot be empty", Toast.LENGTH_SHORT).show();
                return;
            }
            settingsManager.setApiHost(apiHost);

            String apiKey = editApiKey.getText().toString().trim();
            if (apiKey.isEmpty()) {
                Toast.makeText(this, "API Key cannot be empty", Toast.LENGTH_SHORT).show();
                return;
            }
            settingsManager.setApiKey(apiKey);

            // Parse numeric values (UI shows seconds, stored as ms)
            long pollIntervalSec = Long.parseLong(editPollInterval.getText().toString().trim());
            settingsManager.setPollInterval(pollIntervalSec * 1000);

            boolean pollingEnabled = checkPollingEnabled.isChecked();
            settingsManager.setPollingEnabled(pollingEnabled);

            int connectTimeout = Integer.parseInt(editConnectTimeout.getText().toString().trim());
            settingsManager.setConnectTimeout(connectTimeout);

            int readTimeout = Integer.parseInt(editReadTimeout.getText().toString().trim());
            settingsManager.setReadTimeout(readTimeout);

            int maxRetries = Integer.parseInt(editMaxRetries.getText().toString().trim());
            settingsManager.setMaxRetries(maxRetries);

            // Save endpoints
            settingsManager.setEndpointReceive(editEndpointReceive.getText().toString().trim());
            settingsManager.setEndpointOutbound(editEndpointOutbound.getText().toString().trim());
            settingsManager.setEndpointStatus(editEndpointStatus.getText().toString().trim());
            settingsManager.setEndpointCallCdr(editEndpointCallCdr.getText().toString().trim());
            settingsManager.setEndpointCallRecording(editEndpointCallRecording.getText().toString().trim());

            // Save call logging settings
            settingsManager.setCdrEnabled(checkCdrEnabled.isChecked());
            settingsManager.setCallRecordContent(checkCallRecordContent.isChecked());
            settingsManager.setUseAccessibilityRecord(checkUseAccessibilityRecord.isChecked());

            // Reload ApiConfig with new settings
            ApiConfig.loadFromSettings(this);

            // Apply polling toggle immediately without restarting the service
            PollingForegroundService svc = PollingForegroundService.getInstance();
            if (svc != null) {
                ApiMessageService ams = svc.getApiMessageService();
                if (pollingEnabled && !ams.isRunning()) {
                    ams.startPolling();
                } else if (!pollingEnabled && ams.isRunning()) {
                    ams.stopPolling();
                }
            }

            Toast.makeText(this, "Settings saved successfully", Toast.LENGTH_SHORT).show();

        } catch (NumberFormatException e) {
            Toast.makeText(this, "Invalid number format in settings", Toast.LENGTH_SHORT).show();
        }
    }

    private void resetToDefaults() {
        settingsManager.resetToDefaults();
        loadCurrentSettings();
        ApiConfig.loadFromSettings(this);
        Toast.makeText(this, "Settings reset to defaults", Toast.LENGTH_SHORT).show();
    }

    private void testApiConnection() {
        statusText.setText("Testing connection...");
        statusText.setTextColor(0xFF9E9E9E); // Gray

        executor.execute(() -> {
            String result;
            int color;

            try {
                String apiHost = editApiHost.getText().toString().trim();
                String urlStr = "https://" + apiHost +
                    editEndpointOutbound.getText().toString().trim();

                URL url = new URL(urlStr);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Authorization", "Bearer " + editApiKey.getText().toString().trim());
                conn.setRequestProperty("Accept", "application/json");

                int responseCode = conn.getResponseCode();
                conn.disconnect();

                if (responseCode >= 200 && responseCode < 300) {
                    result = "Connection successful (HTTP " + responseCode + ")";
                    color = 0xFF4CAF50; // Green
                } else if (responseCode == 401 || responseCode == 403) {
                    result = "Authentication failed (HTTP " + responseCode + ")";
                    color = 0xFFFF9800; // Orange
                } else {
                    result = "Server responded with HTTP " + responseCode;
                    color = 0xFFFF9800; // Orange
                }

            } catch (Exception e) {
                result = "Connection failed: " + e.getMessage();
                color = 0xFFF44336; // Red
            }

            final String finalResult = result;
            final int finalColor = color;

            mainHandler.post(() -> {
                statusText.setText(finalResult);
                statusText.setTextColor(finalColor);
            });
        });
    }

    private void uploadExistingRecordings() {
        btnUploadExisting.setEnabled(false);
        statusText.setText("Scanning Recordings/CallRecordings...");
        statusText.setTextColor(0xFF9E9E9E);

        executor.execute(() -> {
            CallApiService api = new CallApiService(this);
            List<Uri> uploaded = api.uploadExistingRecordings();

            mainHandler.post(() -> {
                btnUploadExisting.setEnabled(true);
                if (uploaded.isEmpty()) {
                    statusText.setText("No recordings found in CallRecordings");
                    statusText.setTextColor(0xFF9E9E9E);
                    Toast.makeText(this, "No recordings found", Toast.LENGTH_SHORT).show();
                } else {
                    statusText.setText("Uploaded " + uploaded.size()
                            + " recording(s) — tap OK to delete local copies");
                    statusText.setTextColor(0xFF4CAF50);
                    try {
                        PendingIntent pi = MediaStore.createDeleteRequest(
                                getContentResolver(), uploaded);
                        startIntentSenderForResult(
                                pi.getIntentSender(), REQUEST_DELETE_RECORDINGS,
                                null, 0, 0, 0);
                    } catch (Exception e) {
                        // createDeleteRequest failed — uploads still succeeded
                        Toast.makeText(this,
                                "Uploaded " + uploaded.size() + " recording(s)",
                                Toast.LENGTH_SHORT).show();
                    }
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executor != null) {
            executor.shutdown();
        }
    }
}
