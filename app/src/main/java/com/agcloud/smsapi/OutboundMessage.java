package com.agcloud.smsapi;

import java.util.List;

/**
 * Represents a message retrieved from the API to be sent via SMS/MMS.
 */
public class OutboundMessage {

    private String id;           // Unique message ID from the API (for status updates)
    private String to;           // Recipient phone number
    private String body;         // Message text
    private String type;         // "sms" or "mms"
    private List<Attachment> attachments; // For MMS messages

    public OutboundMessage() {
    }

    public OutboundMessage(String id, String to, String body, String type, List<Attachment> attachments) {
        this.id = id;
        this.to = to;
        this.body = body;
        this.type = type;
        this.attachments = attachments;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTo() {
        return to;
    }

    public void setTo(String to) {
        this.to = to;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public List<Attachment> getAttachments() {
        return attachments;
    }

    public void setAttachments(List<Attachment> attachments) {
        this.attachments = attachments;
    }

    /**
     * Determine if this message should be sent as MMS.
     * Only returns true if there are actual attachments with data.
     * A message with type "mms" but no attachments will be sent as SMS.
     */
    public boolean isMms() {
        if (attachments == null || attachments.isEmpty()) {
            return false;
        }
        // Check if any attachment has actual data
        for (Attachment att : attachments) {
            if (att.getData() != null && !att.getData().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Attachment data for MMS messages.
     */
    public static class Attachment {
        private String filename;
        private String contentType;
        private String data; // Base64 encoded

        public Attachment() {
        }

        public Attachment(String filename, String contentType, String data) {
            this.filename = filename;
            this.contentType = contentType;
            this.data = data;
        }

        public String getFilename() {
            return filename;
        }

        public void setFilename(String filename) {
            this.filename = filename;
        }

        public String getContentType() {
            return contentType;
        }

        public void setContentType(String contentType) {
            this.contentType = contentType;
        }

        public String getData() {
            return data;
        }

        public void setData(String data) {
            this.data = data;
        }
    }
}
