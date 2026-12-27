package com.stevejc.earshot;

import android.Manifest;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** The main screen: what's happening, start and stop. Everything you set once is on {@link SettingsActivity}. */
public final class MainActivity extends Screen {

    private static final int WARNING_COLOR = 0xFFD9480F;   // readable on the light and dark themes

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private TextView warning;
    private TextView status;
    private Button ask;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = new Prefs(this);
        setContentView(buildUi());
        requestMissingPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresher);
        healService();
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresher);
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        healService();
    }

    /**
     * The app is on screen, so Android allows the microphone now: restart the
     * service if it died, or give it the mic if it came back from a reboot.
     */
    private void healService() {
        if (!prefs.enabled() || !has(Manifest.permission.BLUETOOTH_CONNECT)) return;
        if (!Status.serviceRunning) {
            RecorderService.start(this, RecorderService.ACTION_START);
        } else if (!Status.micAllowed && prefs.micFallback() && has(Manifest.permission.RECORD_AUDIO)) {
            RecorderService.start(this, RecorderService.ACTION_ENABLE_MIC);
        }
    }

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            String w = warningText();
            warning.setText(w);
            warning.setVisibility(w.isEmpty() ? View.GONE : View.VISIBLE);
            status.setText(statusText());
            ask.setText(Status.requestActive ? "Listening\u2026 tap to send now" : "Ask Jarvis");
            ask.setEnabled(Status.serviceRunning);
            ui.postDelayed(this, 1000);
        }
    };

    private String warningText() {
        if (!prefs.serverSet()) {
            return "The server isn't set up, so recordings stay on this phone. Tap Settings.";
        }
        return Status.uploadWarning;
    }

    private String statusText() {
        StringBuilder s = new StringBuilder();
        s.append("Recording:   ").append(Status.serviceRunning ? "on" : Status.finishing ? "off, sending the last ones" : "off").append('\n');
        s.append("Source:      ").append(Status.source).append('\n');
        s.append("Pendant:     ").append(Status.pendantState).append('\n');
        if (Status.pendantBattery >= 0) s.append("Battery:     ").append(Status.pendantBattery).append("%\n");
        if (Status.pendantCodec >= 0) s.append("Codec:       ").append(codecName(Status.pendantCodec)).append('\n');
        s.append("Frames:      ").append(Status.pendantFrames).append(" received, ")
                .append(Status.pendantLost).append(" lost\n");
        s.append("Phone mic:   ").append(!prefs.micFallback() ? "backup off"
                : Status.micAllowed ? "ready as backup" : "needs a tap (open this app)").append('\n');
        s.append("Hey Jarvis:  ").append(Status.wakeState).append('\n');
        if (!Status.request.isEmpty()) s.append("Request:     ").append(Status.request).append('\n');
        s.append("Queue:       ").append(Status.queuedFiles).append(" files, ")
                .append(String.format(Locale.US, "%.1f MB", Status.queuedBytes / 1e6)).append('\n');
        s.append("Last upload: ").append(Status.lastUploadMillis == 0 ? "never"
                : DateUtils.getRelativeTimeSpanString(Status.lastUploadMillis)).append('\n');
        if (!Status.lastUploadResult.isEmpty()) s.append("             ").append(Status.lastUploadResult).append('\n');
        if (!Status.lastError.isEmpty()) s.append("Last error:  ").append(Status.lastError).append('\n');
        return s.toString();
    }

    private static String codecName(int c) {
        switch (c) {
            case 0: return "PCM 16 kHz";
            case 1: return "PCM 8 kHz";
            case 10: return "mu-law 16 kHz";
            case 11: return "mu-law 8 kHz";
            case 20: return "Opus 10 ms";
            case 21: return "Opus 20 ms";
            default: return "unknown (" + c + ")";
        }
    }

    private View buildUi() {
        LinearLayout col = column("Earshot");

        warning = new TextView(this);
        warning.setTextColor(WARNING_COLOR);
        warning.setTypeface(Typeface.DEFAULT_BOLD);
        warning.setPadding(0, 0, 0, dp(12));
        warning.setVisibility(View.GONE);
        col.addView(warning);

        status = new TextView(this);
        status.setTypeface(Typeface.MONOSPACE);
        status.setTextSize(13);
        col.addView(status);

        Button start = button("Start recording", v -> {
            if (!requestMissingPermissions()) return;
            if (prefs.pendantAddress().isEmpty() && !prefs.micFallback()) {
                toast("Choose a pendant or turn on the phone mic backup in Settings first");
                return;
            }
            RecorderService.start(this, RecorderService.ACTION_START);
        });
        Button stop = button("Stop recording", v -> RecorderService.start(this, RecorderService.ACTION_STOP));
        col.addView(row(start, stop));
        ask = button("Ask Jarvis", v -> RecorderService.start(this, RecorderService.ACTION_ASK));
        col.addView(ask);
        col.addView(button("Settings", v -> startActivity(new Intent(this, SettingsActivity.class))));
        return scrolling(col);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        healService();
    }
}
