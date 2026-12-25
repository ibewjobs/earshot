package com.stevejc.earshot;

/**
 * Decides when waiting uploads deserve an alert, and what it says. Recordings
 * are safe on the phone meanwhile, so short outages stay quiet. No Android in here.
 */
public final class UploadWatch {

    public static final String NOT_SET = "server not set";
    public static final String BAD_TOKEN = "server rejected the token";
    public static final String WIFI_ONLY = "Wi-Fi only";
    public static final String OFFLINE = "no internet";

    static final long WAIT_MS = 30 * 60_000L;
    static final long WIFI_WAIT_MS = 12 * 60 * 60_000L;   // waiting for Wi-Fi was the person's own choice

    private long blockedSince = 0;
    private boolean blocked = false;

    /**
     * Call regularly. queued: recordings waiting; reason: why the last attempt
     * couldn't upload, or empty if it could. Returns the alert text, or null.
     */
    public String check(long now, int queued, String reason) {
        if (queued == 0 || reason == null || reason.isEmpty()) {
            blocked = false;
            return null;
        }
        if (!blocked) {
            blocked = true;
            blockedSince = now;
        }
        if (!NOT_SET.equals(reason) && now - blockedSince < (WIFI_ONLY.equals(reason) ? WIFI_WAIT_MS : WAIT_MS)) return null;
        String what = queued == 1 ? "1 recording is waiting" : queued + " recordings are waiting";
        return what + " on this phone. " + explain(reason);
    }

    /** True if the fix is on the settings page. */
    public static boolean fixInSettings(String reason) {
        return NOT_SET.equals(reason) || BAD_TOKEN.equals(reason) || WIFI_ONLY.equals(reason);
    }

    static String explain(String reason) {
        switch (reason) {
            case NOT_SET: return "The server isn't set up yet: open Settings.";
            case BAD_TOKEN: return "The server doesn't accept the token: check it in Settings.";
            case WIFI_ONLY: return "Uploading is set to Wi-Fi only, and there has been no Wi-Fi.";
            case OFFLINE: return "The phone has no internet connection.";
            default: return "The server can't be reached (" + reason + ").";
        }
    }
}
