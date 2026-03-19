package com.agcloud.smsapi;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.util.Base64;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.FileProvider;

import android.app.ActivityManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Sends MMS messages using either:
 * 1. Direct PDU method (when app is default SMS app) - sends in background
 * 2. Intent method (when not default SMS app) - launches messaging app
 *
 * The method used depends on whether this app is set as the default SMS app.
 */
public class MmsSender {

    private static final String TAG = "MmsSender";
    private static final String MMS_SENT_ACTION = "com.agcloud.smsapi.MMS_SENT";
    private static final String MMS_NOTIFICATION_CHANNEL_ID = "mms_send_channel";
    private static final int MMS_NOTIFICATION_ID = 2001;

    private final Context context;

    public interface MmsSendCallback {
        void onSuccess();
        void onFailure(String error);
    }

    public MmsSender(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * Check if this app is the default SMS app.
     */
    public boolean isDefaultSmsApp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            String defaultSmsPackage = Telephony.Sms.getDefaultSmsPackage(context);
            return context.getPackageName().equals(defaultSmsPackage);
        }
        return false;
    }

    /**
     * Send an MMS message with text and optional attachments.
     * Automatically chooses the appropriate method based on default app status.
     *
     * @param recipient   The recipient phone number
     * @param text        The message body text
     * @param attachments List of attachments (base64 encoded)
     * @param callback    Callback for send result
     */
    public void sendMms(String recipient, String text, List<OutboundMessage.Attachment> attachments, MmsSendCallback callback) {
        Log.i(TAG, "======================================");
        Log.i(TAG, "sendMms() called");
        Log.i(TAG, "  Recipient: " + recipient);
        Log.i(TAG, "  Text: " + (text != null ? text.substring(0, Math.min(50, text.length())) + (text.length() > 50 ? "..." : "") : "null"));
        Log.i(TAG, "  Attachments: " + (attachments != null ? attachments.size() : 0));

        boolean isDefault = isDefaultSmsApp();
        Log.i(TAG, "  Is default SMS app: " + isDefault);

        if (isDefault) {
            Log.i(TAG, "  Using DIRECT PDU method");
            sendMmsDirect(recipient, text, attachments, callback);
        } else {
            Log.i(TAG, "  Using INTENT method (will open messaging app)");
            sendMmsViaIntent(recipient, text, attachments, callback);
        }
    }

    // ============================================================
    // DIRECT PDU METHOD (requires default SMS app status)
    // ============================================================

    /**
     * Send MMS directly using SmsManager (requires being default SMS app).
     */
    private void sendMmsDirect(String recipient, String text, List<OutboundMessage.Attachment> attachments, MmsSendCallback callback) {
        try {
            // Build the MMS PDU
            byte[] pduData = buildMmsPdu(recipient, text, attachments);

            if (pduData == null || pduData.length == 0) {
                if (callback != null) {
                    callback.onFailure("Failed to build MMS PDU");
                }
                return;
            }

            // Write PDU to a temporary file
            Uri contentUri = writePduToFile(pduData);

            if (contentUri == null) {
                if (callback != null) {
                    callback.onFailure("Failed to write PDU file");
                }
                return;
            }

            // Send the MMS
            sendMmsInternal(contentUri, callback);

        } catch (Exception e) {
            Log.e(TAG, "Error sending MMS directly", e);
            if (callback != null) {
                callback.onFailure(e.getMessage());
            }
        }
    }

    /**
     * Build an MMS PDU byte array.
     */
    private byte[] buildMmsPdu(String recipient, String text, List<OutboundMessage.Attachment> attachments) {
        try {
            MmsPduBuilder builder = new MmsPduBuilder();

            builder.setMessageType(MmsPduBuilder.MESSAGE_TYPE_SEND_REQ);
            builder.setTransactionId(UUID.randomUUID().toString().substring(0, 8));
            builder.setMmsVersion(MmsPduBuilder.MMS_VERSION_1_3);
            builder.setRecipient(recipient);
            builder.setContentType("application/vnd.wap.multipart.related");

            if (text != null && !text.isEmpty()) {
                builder.addTextPart(text);
            }

            if (attachments != null) {
                for (OutboundMessage.Attachment attachment : attachments) {
                    byte[] data = Base64.decode(attachment.getData(), Base64.DEFAULT);
                    builder.addMediaPart(attachment.getContentType(), attachment.getFilename(), data);
                }
            }

            return builder.build();

        } catch (Exception e) {
            Log.e(TAG, "Error building MMS PDU", e);
            return null;
        }
    }

    /**
     * Write PDU data to a file and return the content URI.
     */
    private Uri writePduToFile(byte[] pduData) {
        File cacheDir = new File(context.getCacheDir(), "mms");
        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }

        String fileName = "mms_" + System.currentTimeMillis() + ".pdu";
        File pduFile = new File(cacheDir, fileName);

        try (FileOutputStream fos = new FileOutputStream(pduFile)) {
            fos.write(pduData);
            fos.flush();

            return FileProvider.getUriForFile(
                    context,
                    context.getPackageName() + ".fileprovider",
                    pduFile
            );

        } catch (IOException e) {
            Log.e(TAG, "Error writing PDU file", e);
            return null;
        }
    }

    /**
     * Send MMS using SmsManager.sendMultimediaMessage().
     */
    private void sendMmsInternal(Uri contentUri, MmsSendCallback callback) {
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

        int requestCode = (int) (System.currentTimeMillis() & 0xFFFFFF);

        BroadcastReceiver resultReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                int resultCode = getResultCode();

                try {
                    context.unregisterReceiver(this);
                } catch (Exception ignored) {
                }

                if (resultCode == android.app.Activity.RESULT_OK) {
                    Log.i(TAG, "MMS sent successfully");
                    if (callback != null) {
                        callback.onSuccess();
                    }
                } else {
                    String errorMsg = "MMS send failed with code: " + resultCode;
                    Log.e(TAG, errorMsg);
                    if (callback != null) {
                        callback.onFailure(errorMsg);
                    }
                }
            }
        };

        String action = MMS_SENT_ACTION + "." + requestCode;
        IntentFilter filter = new IntentFilter(action);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(resultReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(resultReceiver, filter);
        }

        Intent sentIntent = new Intent(action);
        sentIntent.setPackage(context.getPackageName());

        PendingIntent sentPI = PendingIntent.getBroadcast(
                context,
                requestCode,
                sentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Log.i(TAG, "Sending MMS via SmsManager.sendMultimediaMessage()");

        smsManager.sendMultimediaMessage(
                context,
                contentUri,
                null,
                null,
                sentPI
        );
    }

    // ============================================================
    // INTENT METHOD (when not default SMS app)
    // ============================================================

    /**
     * Send MMS via Intent to the default messaging app.
     */
    private void sendMmsViaIntent(String recipient, String text, List<OutboundMessage.Attachment> attachments, MmsSendCallback callback) {
        Log.i(TAG, "=== sendMmsViaIntent START ===");
        Log.i(TAG, "Recipient: " + recipient);
        Log.i(TAG, "Text length: " + (text != null ? text.length() : 0));
        Log.i(TAG, "Attachments count: " + (attachments != null ? attachments.size() : 0));

        try {
            ArrayList<Uri> attachmentUris = new ArrayList<>();

            if (attachments != null && !attachments.isEmpty()) {
                Log.i(TAG, "Processing " + attachments.size() + " attachments...");
                for (int i = 0; i < attachments.size(); i++) {
                    OutboundMessage.Attachment attachment = attachments.get(i);
                    Log.i(TAG, "Attachment[" + i + "]: filename=" + attachment.getFilename() +
                            ", contentType=" + attachment.getContentType() +
                            ", dataLength=" + (attachment.getData() != null ? attachment.getData().length() : 0));

                    Uri uri = writeAttachmentToFile(attachment);
                    if (uri != null) {
                        Log.i(TAG, "Attachment[" + i + "] written to URI: " + uri);
                        attachmentUris.add(uri);
                    } else {
                        Log.w(TAG, "Attachment[" + i + "] failed to write to file");
                    }
                }
            }

            Log.i(TAG, "Total attachment URIs created: " + attachmentUris.size());
            launchMmsIntent(recipient, text, attachmentUris, callback);

        } catch (Exception e) {
            Log.e(TAG, "Error sending MMS via intent", e);
            if (callback != null) {
                callback.onFailure(e.getMessage());
            }
        }
    }

    /**
     * Write attachment data to a temporary file and return its content URI.
     */
    private Uri writeAttachmentToFile(OutboundMessage.Attachment attachment) {
        Log.d(TAG, "writeAttachmentToFile: Starting...");

        if (attachment.getData() == null || attachment.getData().isEmpty()) {
            Log.w(TAG, "writeAttachmentToFile: Attachment data is null or empty");
            return null;
        }

        File cacheDir = new File(context.getCacheDir(), "mms_attachments");
        if (!cacheDir.exists()) {
            boolean created = cacheDir.mkdirs();
            Log.d(TAG, "writeAttachmentToFile: Cache dir created=" + created + ", path=" + cacheDir.getAbsolutePath());
        }

        String filename = attachment.getFilename();
        if (filename == null || filename.isEmpty()) {
            filename = "attachment_" + System.currentTimeMillis();
            String ext = getExtensionForMimeType(attachment.getContentType());
            if (ext != null) {
                filename += ext;
            }
            Log.d(TAG, "writeAttachmentToFile: Generated filename=" + filename);
        }

        File file = new File(cacheDir, filename);
        Log.d(TAG, "writeAttachmentToFile: Target file path=" + file.getAbsolutePath());

        try (FileOutputStream fos = new FileOutputStream(file)) {
            byte[] data = Base64.decode(attachment.getData(), Base64.DEFAULT);
            Log.d(TAG, "writeAttachmentToFile: Decoded data size=" + data.length + " bytes");

            fos.write(data);
            fos.flush();
            Log.d(TAG, "writeAttachmentToFile: File written successfully, size=" + file.length());

            String authority = context.getPackageName() + ".fileprovider";
            Log.d(TAG, "writeAttachmentToFile: FileProvider authority=" + authority);

            Uri uri = FileProvider.getUriForFile(context, authority, file);
            Log.i(TAG, "writeAttachmentToFile: FileProvider URI=" + uri);
            return uri;

        } catch (IOException e) {
            Log.e(TAG, "writeAttachmentToFile: IOException writing file", e);
            return null;
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "writeAttachmentToFile: FileProvider error - check file_paths.xml config", e);
            return null;
        } catch (Exception e) {
            Log.e(TAG, "writeAttachmentToFile: Unexpected error", e);
            return null;
        }
    }

    private String getExtensionForMimeType(String mimeType) {
        if (mimeType == null) return null;

        switch (mimeType.toLowerCase()) {
            case "image/jpeg":
                return ".jpg";
            case "image/png":
                return ".png";
            case "image/gif":
                return ".gif";
            case "image/webp":
                return ".webp";
            case "video/mp4":
                return ".mp4";
            case "video/3gpp":
                return ".3gp";
            case "audio/mpeg":
                return ".mp3";
            case "audio/ogg":
                return ".ogg";
            default:
                return null;
        }
    }

    /**
     * Check if the app is currently in the foreground (has a visible activity).
     * Background Activity Launch (BAL) restrictions block startActivity() calls
     * from background contexts (including foreground services) on Android 10+.
     * The startActivity() call doesn't throw an exception - it just silently fails.
     */
    private boolean isAppInForeground() {
        ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (activityManager == null) {
            return false;
        }

        List<ActivityManager.RunningAppProcessInfo> appProcesses = activityManager.getRunningAppProcesses();
        if (appProcesses == null) {
            return false;
        }

        String packageName = context.getPackageName();
        for (ActivityManager.RunningAppProcessInfo appProcess : appProcesses) {
            if (appProcess.processName.equals(packageName)) {
                // IMPORTANCE_FOREGROUND means an Activity is visible
                // IMPORTANCE_FOREGROUND_SERVICE means a foreground service is running but no visible activity
                boolean isForeground = appProcess.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
                Log.d(TAG, "App process importance: " + appProcess.importance + ", isForeground: " + isForeground);
                return isForeground;
            }
        }
        return false;
    }

    /**
     * Launch an Intent to send MMS directly to the default SMS app.
     * Uses ACTION_SEND with EXTRA_STREAM for attachments and address extra for recipient.
     *
     * IMPORTANT: On Android 10+, Background Activity Launch (BAL) restrictions prevent
     * startActivity() from working when called from a background context (including
     * foreground services). The call doesn't throw an exception - it silently fails.
     * Therefore, we proactively show a notification when running from background.
     */
    private void launchMmsIntent(String recipient, String text, ArrayList<Uri> attachmentUris, MmsSendCallback callback) {
        Log.i(TAG, "=== launchMmsIntent START ===");
        Log.i(TAG, "Recipient: " + recipient);
        Log.i(TAG, "Text: " + (text != null ? text.substring(0, Math.min(50, text.length())) + "..." : "null"));
        Log.i(TAG, "Attachment URIs count: " + attachmentUris.size());

        // Check if we're running from a background context
        // On Android 10+, startActivity() from background silently fails (no exception)
        // so we need to proactively use the notification approach
        boolean inForeground = isAppInForeground();
        Log.i(TAG, "App in foreground: " + inForeground);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !inForeground) {
            Log.i(TAG, "Running from background on Android 10+, using notification approach");
            showMmsNotification(recipient, text, attachmentUris, callback);
            return;
        }

        // Get the default SMS app package, excluding ourselves
        String defaultSmsPackage = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            String pkg = Telephony.Sms.getDefaultSmsPackage(context);
            if (pkg != null && !pkg.equals(context.getPackageName())) {
                defaultSmsPackage = pkg;
            }
        }
        // If the system returned null or returned us, find any SMS app that isn't us
        if (defaultSmsPackage == null) {
            Intent probe = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"));
            List<android.content.pm.ResolveInfo> handlers =
                    context.getPackageManager().queryIntentActivities(probe, 0);
            for (android.content.pm.ResolveInfo info : handlers) {
                String pkg = info.activityInfo.packageName;
                if (!pkg.equals(context.getPackageName())) {
                    defaultSmsPackage = pkg;
                    break;
                }
            }
        }
        Log.i(TAG, "Default SMS package: " + defaultSmsPackage);

        // Use ACTION_SENDTO with smsto: scheme for all cases - this ensures recipient is pre-filled
        // Google Messages ignores the "address" extra when using ACTION_SEND/ACTION_SEND_MULTIPLE
        Log.i(TAG, "Using ACTION_SENDTO with smsto: scheme");
        Intent intent = new Intent(Intent.ACTION_SENDTO);
        intent.setData(Uri.parse("smsto:" + recipient));

        // Add message body
        if (text != null && !text.isEmpty()) {
            intent.putExtra("sms_body", text);
            Log.d(TAG, "Added 'sms_body' extra");
        }

        // Add attachments via EXTRA_STREAM - Google Messages supports this with ACTION_SENDTO
        if (!attachmentUris.isEmpty()) {
            if (attachmentUris.size() == 1) {
                intent.putExtra(Intent.EXTRA_STREAM, attachmentUris.get(0));
                Log.d(TAG, "Added single attachment: " + attachmentUris.get(0));
            } else {
                intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, attachmentUris);
                for (int i = 0; i < attachmentUris.size(); i++) {
                    Log.d(TAG, "Attachment URI[" + i + "]: " + attachmentUris.get(i));
                }
            }
        }

        // Grant read permission flag
        if (!attachmentUris.isEmpty()) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }

        // Required for launching from non-Activity context
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        // Grant URI permissions to the default SMS app directly
        if (!attachmentUris.isEmpty() && defaultSmsPackage != null) {
            for (Uri uri : attachmentUris) {
                try {
                    context.grantUriPermission(defaultSmsPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Log.d(TAG, "Granted URI permission to: " + defaultSmsPackage);
                } catch (Exception e) {
                    Log.w(TAG, "Could not grant URI permission to " + defaultSmsPackage + ": " + e.getMessage());
                }
            }
        }

        // Set target package to default SMS app
        if (defaultSmsPackage != null) {
            intent.setPackage(defaultSmsPackage);
            Log.i(TAG, "Set target package: " + defaultSmsPackage);
        }

        try {
            context.startActivity(intent);
            Log.i(TAG, "=== MMS intent launched successfully ===");
            if (callback != null) {
                callback.onSuccess();
            }
            return;
        } catch (android.app.BackgroundServiceStartNotAllowedException e) {
            Log.w(TAG, "Background activity launch blocked (BackgroundServiceStartNotAllowedException)");
            showMmsNotification(recipient, text, attachmentUris, callback);
            return;
        } catch (Exception e) {
            String errorMsg = e.getMessage();
            Log.w(TAG, "Direct launch failed: " + errorMsg);

            // Check if this is a background activity restriction
            if (errorMsg != null && (errorMsg.contains("Background") || errorMsg.contains("background"))) {
                Log.i(TAG, "Detected background restriction, showing notification");
                showMmsNotification(recipient, text, attachmentUris, callback);
                return;
            }

            // Try without package restriction
            intent.setPackage(null);
        }

        // Fallback: try without specific package
        Log.i(TAG, "Trying without package restriction");
        try {
            context.startActivity(intent);
            Log.i(TAG, "=== MMS intent launched (no package restriction) ===");
            if (callback != null) {
                callback.onSuccess();
            }
        } catch (Exception e) {
            Log.w(TAG, "Launch without package also failed: " + e.getMessage());
            // Final fallback: show notification
            showMmsNotification(recipient, text, attachmentUris, callback);
        }
    }

    /**
     * Show a notification that allows the user to tap to open the MMS compose screen.
     * This is used when background activity launch is blocked.
     *
     * Uses a trampoline activity pattern: the notification launches MmsTrampolineActivity
     * (within this app), which then launches the messaging app. This bypasses Android's
     * Background Activity Launch (BAL) restrictions because:
     * 1. Notifications can always launch activities within their own app
     * 2. A foreground activity (the trampoline) can launch other activities
     */
    private void showMmsNotification(String recipient, String text, ArrayList<Uri> attachmentUris, MmsSendCallback callback) {
        Log.i(TAG, "=== showMmsNotification START ===");

        // Create notification channel for Android O+
        NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) {
            Log.e(TAG, "NotificationManager not available");
            if (callback != null) {
                callback.onFailure("Cannot show notification - NotificationManager not available");
            }
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = notificationManager.getNotificationChannel(MMS_NOTIFICATION_CHANNEL_ID);
            if (channel == null) {
                channel = new NotificationChannel(
                        MMS_NOTIFICATION_CHANNEL_ID,
                        "MMS Send",
                        NotificationManager.IMPORTANCE_HIGH
                );
                channel.setDescription("Notifications for sending MMS messages");
                channel.enableVibration(true);
                notificationManager.createNotificationChannel(channel);
                Log.d(TAG, "Created notification channel: " + MMS_NOTIFICATION_CHANNEL_ID);
            }
        }

        // Build intent for the trampoline activity (within our app)
        // The trampoline will then launch the messaging app
        Intent trampolineIntent = new Intent(context, MmsTrampolineActivity.class);
        trampolineIntent.putExtra(MmsTrampolineActivity.EXTRA_RECIPIENT, recipient);
        trampolineIntent.putExtra(MmsTrampolineActivity.EXTRA_TEXT, text);
        trampolineIntent.putParcelableArrayListExtra(MmsTrampolineActivity.EXTRA_ATTACHMENT_URIS, attachmentUris);
        trampolineIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        // Create PendingIntent - use FLAG_MUTABLE so extras can be properly read
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pendingFlags |= PendingIntent.FLAG_MUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                MMS_NOTIFICATION_ID,
                trampolineIntent,
                pendingFlags
        );

        // Build notification
        String notificationTitle = "MMS Ready to Send";
        String notificationText = "Tap to send MMS to " + recipient;
        if (!attachmentUris.isEmpty()) {
            notificationText += " with " + attachmentUris.size() + " attachment(s)";
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, MMS_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(notificationTitle)
                .setContentText(notificationText)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent);

        // Show notification
        notificationManager.notify(MMS_NOTIFICATION_ID, builder.build());
        Log.i(TAG, "=== MMS notification shown ===");

        if (callback != null) {
            // Report success since the notification was shown
            // The user will need to tap it to complete sending
            callback.onSuccess();
        }
    }

    private String getMimeTypeFromUri(Uri uri) {
        String type = context.getContentResolver().getType(uri);
        return type != null ? type : "image/jpeg";
    }

    // ============================================================
    // CACHE CLEANUP
    // ============================================================

    /**
     * Clean up old cache files (PDU and attachments).
     */
    public void cleanupCache() {
        cleanupDirectory(new File(context.getCacheDir(), "mms"));
        cleanupDirectory(new File(context.getCacheDir(), "mms_attachments"));
    }

    private void cleanupDirectory(File dir) {
        if (dir.exists()) {
            File[] files = dir.listFiles();
            if (files != null) {
                long now = System.currentTimeMillis();
                for (File file : files) {
                    if (now - file.lastModified() > 3600000) {
                        file.delete();
                    }
                }
            }
        }
    }

    // ============================================================
    // MMS PDU BUILDER
    // ============================================================

    /**
     * Inner class to build MMS PDU data.
     * Implements WAP-209-MMS encoding for SendReq messages.
     */
    private static class MmsPduBuilder {

        static final int MESSAGE_TYPE_SEND_REQ = 0x80;
        static final int MMS_VERSION_1_3 = 0x93;

        private static final int HEADER_MESSAGE_TYPE = 0x8C;
        private static final int HEADER_TRANSACTION_ID = 0x98;
        private static final int HEADER_MMS_VERSION = 0x8D;
        private static final int HEADER_TO = 0x97;
        private static final int HEADER_CONTENT_TYPE = 0x84;

        private int messageType;
        private String transactionId;
        private int mmsVersion;
        private String recipient;
        private String contentType;

        private final List<MmsPart> parts = new ArrayList<>();

        void setMessageType(int type) {
            this.messageType = type;
        }

        void setTransactionId(String id) {
            this.transactionId = id;
        }

        void setMmsVersion(int version) {
            this.mmsVersion = version;
        }

        void setRecipient(String recipient) {
            this.recipient = recipient;
        }

        void setContentType(String contentType) {
            this.contentType = contentType;
        }

        void addTextPart(String text) {
            MmsPart part = new MmsPart();
            part.contentType = "text/plain; charset=utf-8";
            part.contentId = "<text_0>";
            part.data = text.getBytes(StandardCharsets.UTF_8);
            parts.add(part);
        }

        void addMediaPart(String contentType, String filename, byte[] data) {
            MmsPart part = new MmsPart();
            part.contentType = contentType;
            part.contentId = "<" + filename + ">";
            part.contentLocation = filename;
            part.data = data;
            parts.add(part);
        }

        byte[] build() {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();

            try {
                writeHeader(baos, HEADER_MESSAGE_TYPE, messageType);
                writeTextHeader(baos, HEADER_TRANSACTION_ID, transactionId);
                writeHeader(baos, HEADER_MMS_VERSION, mmsVersion);
                writeAddressHeader(baos, HEADER_TO, recipient);
                writeMultipartBody(baos);

            } catch (IOException e) {
                Log.e(TAG, "Error building PDU", e);
                return null;
            }

            return baos.toByteArray();
        }

        private void writeHeader(ByteArrayOutputStream baos, int header, int value) {
            baos.write(header);
            baos.write(value);
        }

        private void writeTextHeader(ByteArrayOutputStream baos, int header, String value) throws IOException {
            baos.write(header);
            baos.write(value.getBytes(StandardCharsets.US_ASCII));
            baos.write(0x00);
        }

        private void writeAddressHeader(ByteArrayOutputStream baos, int header, String address) throws IOException {
            baos.write(header);
            String formattedAddress = address + "/TYPE=PLMN";
            baos.write(formattedAddress.getBytes(StandardCharsets.US_ASCII));
            baos.write(0x00);
        }

        private void writeMultipartBody(ByteArrayOutputStream baos) throws IOException {
            baos.write(HEADER_CONTENT_TYPE);

            ByteArrayOutputStream bodyStream = new ByteArrayOutputStream();
            writeUintvar(bodyStream, parts.size());

            for (MmsPart part : parts) {
                writePart(bodyStream, part);
            }

            byte[] body = bodyStream.toByteArray();

            String ctValue = contentType + "; start=\"<smil>\"; type=\"application/smil\"";
            baos.write(ctValue.getBytes(StandardCharsets.US_ASCII));
            baos.write(0x00);

            baos.write(body);
        }

        private void writePart(ByteArrayOutputStream baos, MmsPart part) throws IOException {
            ByteArrayOutputStream partHeaders = new ByteArrayOutputStream();

            partHeaders.write(part.contentType.getBytes(StandardCharsets.US_ASCII));
            partHeaders.write(0x00);

            if (part.contentId != null) {
                partHeaders.write(0x8E);
                partHeaders.write(part.contentId.getBytes(StandardCharsets.US_ASCII));
                partHeaders.write(0x00);
            }

            if (part.contentLocation != null) {
                partHeaders.write(0x8F);
                partHeaders.write(part.contentLocation.getBytes(StandardCharsets.US_ASCII));
                partHeaders.write(0x00);
            }

            byte[] headers = partHeaders.toByteArray();

            writeUintvar(baos, headers.length);
            writeUintvar(baos, part.data.length);
            baos.write(headers);
            baos.write(part.data);
        }

        private void writeUintvar(ByteArrayOutputStream baos, int value) {
            if (value < 0x80) {
                baos.write(value);
            } else {
                List<Integer> bytes = new ArrayList<>();
                while (value > 0) {
                    bytes.add(0, value & 0x7F);
                    value >>= 7;
                }
                for (int i = 0; i < bytes.size(); i++) {
                    int b = bytes.get(i);
                    if (i < bytes.size() - 1) {
                        b |= 0x80;
                    }
                    baos.write(b);
                }
            }
        }

        private static class MmsPart {
            String contentType;
            String contentId;
            String contentLocation;
            byte[] data;
        }
    }
}
