package edu.hcmus.chat.common.protocol.frame;

/**
 * "AP-1.0 &lt;code&gt;-&lt;name&gt;" plus headers and body.
 * Keeps the raw code and name, so a code missing from ApStatus still round-trips.
 */
public class ApResponse extends ApFrame {

    private final int statusCode;
    private final String statusName;

    public ApResponse(ApStatus status) {
        this(status.code(), status.text());
    }

    public ApResponse(int statusCode, String statusName) {
        if (statusCode < 100 || statusCode > 999) {
            throw new IllegalArgumentException("Status code must have 3 digits: " + statusCode);
        }
        if (statusName == null || statusName.isBlank() || statusName.contains("\r") || statusName.contains("\n")) {
            throw new IllegalArgumentException("Status name must be one non-empty line");
        }
        this.statusCode = statusCode;
        this.statusName = statusName;
    }

    public int statusCode() {
        return statusCode;
    }

    public String statusName() {
        return statusName;
    }

    /**
     * Null when the code is not one of the ApStatus values.
     */
    public ApStatus status() {
        return ApStatus.fromCode(statusCode);
    }

    public boolean isSuccess() {
        return statusCode >= 200 && statusCode < 300;
    }

    @Override
    public String startLineContent() {
        return statusCode + "-" + statusName;
    }
}
