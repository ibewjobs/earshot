package com.stevejc.earshot;

/** Live state the service publishes and the screen reads. Fields are volatile; no locking needed. */
public final class Status {

    private Status() {}

    public static volatile boolean serviceRunning = false;
    public static volatile String source = "idle";          // pendant, phone, none, idle
    public static volatile String pendantState = "not set up";
    public static volatile int pendantBattery = -1;
    public static volatile int pendantCodec = -1;
    public static volatile long pendantFrames = 0;
    public static volatile long pendantLost = 0;
    public static volatile boolean micAllowed = false;      // false after a reboot until you tap the prompt
    public static volatile int queuedFiles = 0;
    public static volatile long queuedBytes = 0;
    public static volatile long lastUploadMillis = 0;
    public static volatile String lastUploadResult = "";
    public static volatile String wakeState = "off";        // Hey Jarvis: off, fetching, listening, or what went wrong
    public static volatile boolean requestActive = false;   // a request to Jarvis is being recorded
    public static volatile String request = "";             // how the last request went
    public static volatile boolean finishing = false;       // stopped, sending the last recordings
    public static volatile String uploadBlockedBy = "";     // why uploads can't go ahead; empty when they can
    public static volatile String uploadWarning = "";       // shown on the main screen; empty when all is well
    public static volatile String lastError = "";
}
