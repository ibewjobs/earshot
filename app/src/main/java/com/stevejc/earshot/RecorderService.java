package com.stevejc.earshot;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;

/**
 * The always-on recorder. Runs as a foreground service that records from the
 * pendant when it is streaming and from the phone's mic when it isn't.
 *
 * Android rules that shape this class:
 * - The phone mic needs a "microphone" foreground service, which Android only
 *   allows to start while the app is on screen, and never from boot. So after a
 *   reboot (or if Android restarts the service) the service runs as a
 *   "connectedDevice" service, records from the pendant, and posts a
 *   notification asking you to tap it; opening the app turns the mic back on.
 * - The pendant needs only Bluetooth, which may start at boot.
 */
public final class RecorderService extends Service {

    public static final String ACTION_START = "com.stevejc.earshot.START";
    public static final String ACTION_STOP = "com.stevejc.earshot.STOP";
    public static final String ACTION_ENABLE_MIC = "com.stevejc.earshot.ENABLE_MIC";
    public static final String ACTION_BOOT = "com.stevejc.earshot.BOOT";
    public static final String ACTION_SETTINGS_CHANGED = "com.stevejc.earshot.SETTINGS";

    private static final String TAG = "Earshot";
    private static final String CH_STATUS = "status";
    private static final String CH_ALERTS = "alerts";
    private static final int ID_STATUS = 1;
    private static final int ID_MIC_PROMPT = 2;
    private static final int ID_ALERT = 3;
    private static final int ID_UPLOAD_ALERT = 4;

    private static final long PENDANT_LIVE_MS = 5_000;      // audio this recent = pendant is live
    private static final long FALLBACK_AFTER_MS = 10_000;   // pendant silent this long -> phone mic
    private static final long STALL_RESTART_MS = 20_000;    // connected but no audio -> reconnect
    private static final long NOT_RECORDING_ALERT_MS = 10 * 60_000;

    private HandlerThread coreThread;
    private Handler h;
    private Prefs prefs;
    private ChunkStore store;
    private PendantRecorder pendant;
    private PendantLink link;
    private PhoneMic mic;
    private Uploader uploader;

    private boolean started = false;
    private PowerManager.WakeLock wakeLock;
    private long pendantDownSince = 0;
    private long notRecordingSince = 0;
    private boolean alertShown = false;
    private final UploadWatch uploadWatch = new UploadWatch();
    private boolean uploadAlertShown = false;
    private String linkedAddress = "";
    private String lastNotifText = "";

    public static void start(Context c, String action) {
        Intent i = new Intent(c, RecorderService.class).setAction(action);
        c.startForegroundService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        createChannels();
        coreThread = new HandlerThread("earshot-core");
        coreThread.start();
        h = new Handler(coreThread.getLooper());
        store = new ChunkStore(new File(getFilesDir(), "audio"));
        uploader = new Uploader(this, store, prefs);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null || intent.getAction() == null ? ACTION_START : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            prefs.setEnabled(false);
            // Promote briefly: startForegroundService() requires it even when we're about to stop.
            goForeground(false);
            shutdown();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        boolean wantMic = !ACTION_BOOT.equals(action) && prefs.micFallback()
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean micOk = goForeground(wantMic);
        if (!foregroundOk) {
            // Usually means Bluetooth permission was revoked; the screen asks for it again.
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs.setEnabled(true);
        Status.micAllowed = micOk;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (micOk || !prefs.micFallback()) {
            nm.cancel(ID_MIC_PROMPT);
        } else {
            postMicPrompt();
        }

        if (!started) {
            started = true;
            h.post(this::startCore);
        } else if (ACTION_SETTINGS_CHANGED.equals(action)) {
            // A newly chosen pendant: drop the old link and connect to the new address.
            // Other settings leave the link alone, so changing them costs no audio.
            h.post(() -> {
                if (link == null || prefs.pendantAddress().equals(linkedAddress)) return;
                linkedAddress = prefs.pendantAddress();
                link.stop();
                pendant.close();
                link.start(linkedAddress);
            });
        }
        uploader.poke();
        return START_STICKY;
    }

    private boolean foregroundOk = false;

    /**
     * Enters the foreground. Tries with the microphone type when asked; if
     * Android refuses (app not on screen, or at boot) falls back to Bluetooth
     * only. Returns whether the microphone type is active.
     */
    private boolean goForeground(boolean withMic) {
        Notification n = statusNotification("Starting");
        int bt = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        if (withMic) {
            try {
                startForeground(ID_STATUS, n, bt | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                foregroundOk = true;
                return true;
            } catch (RuntimeException e) {
                Log.i(TAG, "microphone foreground refused, continuing with Bluetooth only: " + e);
            }
        }
        try {
            startForeground(ID_STATUS, n, bt);
            foregroundOk = true;
        } catch (RuntimeException e) {
            Log.e(TAG, "could not enter foreground", e);
            Status.lastError = "Android refused to start the recorder: " + e.getMessage();
            foregroundOk = false;
        }
        return false;
    }

    private void startCore() {
        int recovered = store.recoverParts(PendantRecorder.MIN_CHUNK_BYTES);
        if (recovered > 0) Log.i(TAG, "recovered " + recovered + " unfinished chunks");
        long chunkMs = prefs.chunkMinutes() * 60_000L;

        pendant = new PendantRecorder(store, chunkMs, System::currentTimeMillis, new PendantRecorder.Listener() {
            @Override public void onChunkPublished(File file) { uploader.poke(); }
            @Override public void onError(String m, Exception e) { noteError(m, e); }
        });
        mic = new PhoneMic(this, store, chunkMs, new PhoneMic.Listener() {
            @Override public void onChunkPublished(File file) { uploader.poke(); }
            @Override public void onError(String m, Exception e) {
                noteError(m, e);
                // MediaRecorder errors are unrecoverable for that instance; start over.
                h.post(() -> { if (mic != null) mic.stop(); });
            }
        });
        link = new PendantLink(this, h, new PendantLink.Listener() {
            @Override public void onReady(int codec) {
                Status.pendantCodec = codec;
                if (!PendantRecorder.isSupportedCodec(codec)) {
                    noteError("pendant uses unsupported codec " + codec, null);
                }
                pendant.setCodec(codec, prefs.pendantAddress());
            }
            @Override public void onAudio(byte[] value) { pendant.onNotification(value); }
            @Override public void onBattery(int percent) { Status.pendantBattery = percent; }
            @Override public void onDisconnected() { pendant.close(); }
            @Override public void onState(String human) { Status.pendantState = human; }
        });

        // Keeps the one-second loop running with the screen off, so the switch to the
        // phone mic and the upload retries aren't delayed by the CPU sleeping. Recording
        // audio keeps the CPU busy anyway, so the extra battery cost is small.
        wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earshot:recorder");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
        uploader.start();
        linkedAddress = prefs.pendantAddress();
        link.start(linkedAddress);
        Status.serviceRunning = true;
        h.post(this::tick);
    }

    private void tick() {
        if (!started) return;
        long now = System.currentTimeMillis();
        link.tick();
        pendant.tick();
        mic.tick();

        boolean pendantLive = link.isReady() && now - pendant.lastAudioMillis() < PENDANT_LIVE_MS;
        if (link.isReady() && !pendantLive
                && now - Math.max(link.readySinceMillis(), pendant.lastAudioMillis()) > STALL_RESTART_MS) {
            Status.pendantState = "connected but silent, reconnecting";
            link.restart(true);
        }

        String source;
        if (pendantLive) {
            pendantDownSince = 0;
            if (mic.isRecording()) mic.stop();
            source = "pendant";
        } else {
            if (pendantDownSince == 0) pendantDownSince = now;
            boolean fallbackDue = now - pendantDownSince > FALLBACK_AFTER_MS;
            if (fallbackDue && prefs.micFallback() && Status.micAllowed) mic.start();
            if (!prefs.micFallback() && mic.isRecording()) mic.stop();
            source = mic.isRecording() ? "phone" : (fallbackDue ? "none" : "pendant (reconnecting)");
        }

        Status.source = source;
        Status.pendantFrames = pendant.framesReceived();
        Status.pendantLost = pendant.framesLost();
        updateNotification(source);
        checkNotRecording(source, now);
        checkUploads(now);
        h.postDelayed(this::tick, 1000);
    }

    private void checkNotRecording(String source, long now) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (!"none".equals(source)) {
            notRecordingSince = 0;
            if (alertShown) {
                nm.cancel(ID_ALERT);
                alertShown = false;
            }
            return;
        }
        if (notRecordingSince == 0) notRecordingSince = now;
        if (!alertShown && now - notRecordingSince > NOT_RECORDING_ALERT_MS) {
            String why = Status.micAllowed ? "pendant out of reach and phone mic unavailable"
                    : "pendant out of reach; tap to turn the phone mic on";
            nm.notify(ID_ALERT, alert("Not recording", why));
            alertShown = true;
        }
    }

    /** Recordings are piling up on the phone: say so, and why. */
    private void checkUploads(long now) {
        String reason = Status.uploadBlockedBy;
        String text = uploadWatch.check(now, Status.queuedFiles, reason);
        Status.uploadWarning = text == null ? "" : text;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (text == null) {
            if (uploadAlertShown) nm.cancel(ID_UPLOAD_ALERT);
            uploadAlertShown = false;
        } else if (!uploadAlertShown) {
            Class<?> screen = UploadWatch.fixInSettings(reason) ? SettingsActivity.class : MainActivity.class;
            nm.notify(ID_UPLOAD_ALERT, alert("Recordings aren't uploading", text, openApp(Intent.ACTION_MAIN, screen)));
            uploadAlertShown = true;
        }
    }

    private void noteError(String message, Exception e) {
        Log.w(TAG, message, e);
        Status.lastError = message + (e == null ? "" : ": " + e.getMessage());
    }

    private void shutdown() {
        if (!started) return;
        started = false;
        Status.serviceRunning = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        Status.source = "idle";
        uploader.stop();
        h.post(() -> {
            if (link != null) link.stop();
            if (pendant != null) pendant.close();
            if (mic != null) mic.stop();
        });
        Status.uploadWarning = "";
        uploadAlertShown = false;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.cancel(ID_MIC_PROMPT);
        nm.cancel(ID_UPLOAD_ALERT);
    }

    @Override
    public void onDestroy() {
        shutdown();
        coreThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---- notifications ----

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel status = new NotificationChannel(CH_STATUS, "Recording status", NotificationManager.IMPORTANCE_LOW);
        status.setShowBadge(false);
        nm.createNotificationChannel(status);
        nm.createNotificationChannel(new NotificationChannel(CH_ALERTS, "Needs attention", NotificationManager.IMPORTANCE_HIGH));
    }

    private PendingIntent openApp(String action) {
        return openApp(action, MainActivity.class);
    }

    private PendingIntent openApp(String action, Class<?> screen) {
        Intent i = new Intent(this, screen).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, action.hashCode(), i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification statusNotification(String text) {
        return new Notification.Builder(this, CH_STATUS)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Earshot")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp(Intent.ACTION_MAIN))
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .build();
    }

    private void updateNotification(String source) {
        String text;
        switch (source) {
            case "pendant": text = "Recording from pendant"; break;
            case "phone": text = "Recording from phone mic (pendant out of reach)"; break;
            case "none": text = "Not recording: pendant out of reach"; break;
            default: text = "Reconnecting to pendant";
        }
        if (Status.queuedFiles > 0) text += " · " + Status.queuedFiles + " waiting to upload";
        if (text.equals(lastNotifText)) return;
        lastNotifText = text;
        getSystemService(NotificationManager.class).notify(ID_STATUS, statusNotification(text));
    }

    private void postMicPrompt() {
        getSystemService(NotificationManager.class).notify(ID_MIC_PROMPT,
                alert("Tap to turn on the phone mic",
                        "The pendant is recording. Android needs a tap before the phone mic can be the backup again."));
    }

    private Notification alert(String title, String text) {
        return alert(title, text, openApp(ACTION_ENABLE_MIC));
    }

    private Notification alert(String title, String text, PendingIntent onTap) {
        return new Notification.Builder(this, CH_ALERTS)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(onTap)
                .setGroup("alert: " + title)   // on its own, not folded in with the status, so a tap lands on it
                .setAutoCancel(false)
                .build();
    }
}
