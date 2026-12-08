package com.stevejc.earshot;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One screen: status, start/stop, pendant pairing and server settings. Built in code, no layouts. */
@SuppressLint("MissingPermission")   // permissions are requested in onCreate and checked before use
public final class MainActivity extends Activity {

    private static final String[] PERMS = {
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private TextView status;
    private TextView pendantLabel;
    private EditText url;
    private EditText token;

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
            status.setText(statusText());
            pendantLabel.setText(prefs.pendantAddress().isEmpty() ? "No pendant chosen"
                    : "Pendant: " + prefs.pendantName() + " (" + prefs.pendantAddress() + ")");
            ui.postDelayed(this, 1000);
        }
    };

    private String statusText() {
        StringBuilder s = new StringBuilder();
        s.append("Recording:   ").append(Status.serviceRunning ? "on" : "off").append('\n');
        s.append("Source:      ").append(Status.source).append('\n');
        s.append("Pendant:     ").append(Status.pendantState).append('\n');
        if (Status.pendantBattery >= 0) s.append("Battery:     ").append(Status.pendantBattery).append("%\n");
        if (Status.pendantCodec >= 0) s.append("Codec:       ").append(codecName(Status.pendantCodec)).append('\n');
        s.append("Frames:      ").append(Status.pendantFrames).append(" received, ")
                .append(Status.pendantLost).append(" lost\n");
        s.append("Phone mic:   ").append(!prefs.micFallback() ? "backup off"
                : Status.micAllowed ? "ready as backup" : "needs a tap (open this app)").append('\n');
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

    // ---- UI ----

    private View buildUi() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);

        // The theme has no action bar (Android 15 draws apps edge-to-edge, and the
        // framework bar covered the top of this column), so the title lives here.
        TextView title = new TextView(this);
        title.setText("Earshot");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, 0, 0, dp(12));
        col.addView(title);

        status = new TextView(this);
        status.setTypeface(Typeface.MONOSPACE);
        status.setTextSize(13);
        col.addView(status);

        Button start = button("Start recording", v -> {
            if (!requestMissingPermissions()) return;
            if (prefs.pendantAddress().isEmpty() && !prefs.micFallback()) {
                toast("Choose a pendant or turn on the phone mic backup first");
                return;
            }
            RecorderService.start(this, RecorderService.ACTION_START);
        });
        Button stop = button("Stop recording", v -> RecorderService.start(this, RecorderService.ACTION_STOP));
        col.addView(row(start, stop));

        col.addView(header("Pendant"));
        pendantLabel = new TextView(this);
        col.addView(pendantLabel);
        col.addView(button("Find pendant", v -> scanForPendant()));

        col.addView(header("Server"));
        url = edit("https://stt.example.com/earshot", InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(prefs.serverUrl());
        token = edit("Upload token", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setText(prefs.token());
        col.addView(url);
        col.addView(token);
        Button save = button("Save", v -> {
            prefs.setServer(url.getText().toString(), token.getText().toString());
            toast("Saved");
            if (Status.serviceRunning) RecorderService.start(this, RecorderService.ACTION_SETTINGS_CHANGED);
        });
        Button test = button("Test server", v -> {
            String u = url.getText().toString(), t = token.getText().toString();
            new Thread(() -> {
                String r = Uploader.testServer(u, t);
                ui.post(() -> new AlertDialog.Builder(this).setMessage(r).setPositiveButton("OK", null).show());
            }).start();
        });
        col.addView(row(save, test));

        col.addView(header("Options"));
        CheckBox wifi = new CheckBox(this);
        wifi.setText("Upload on Wi-Fi only (audio waits on the phone until then)");
        wifi.setChecked(prefs.wifiOnly());
        wifi.setOnCheckedChangeListener((b, on) -> prefs.setWifiOnly(on));
        col.addView(wifi);
        CheckBox micBox = new CheckBox(this);
        micBox.setText("Use the phone mic when the pendant is out of reach");
        micBox.setChecked(prefs.micFallback());
        micBox.setOnCheckedChangeListener((b, on) -> {
            prefs.setMicFallback(on);
            if (Status.serviceRunning) RecorderService.start(this, RecorderService.ACTION_SETTINGS_CHANGED);
        });
        col.addView(micBox);
        col.addView(button("Battery: let Earshot run unrestricted", v -> askBatteryExemption()));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        // Keep content clear of the status bar, navigation bar, camera cutout and keyboard.
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        return scroll;
    }

    private void askBatteryExemption() {
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) {
            toast("Already unrestricted. On Samsung, also add Earshot to Never sleeping apps.");
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName())));
    }

    // ---- pendant scan ----

    private void scanForPendant() {
        if (!has(Manifest.permission.BLUETOOTH_SCAN) || !has(Manifest.permission.BLUETOOTH_CONNECT)) {
            requestMissingPermissions();
            return;
        }
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            toast("Turn Bluetooth on first");
            return;
        }
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            toast("Bluetooth scanner unavailable");
            return;
        }
        if (Status.serviceRunning && Status.pendantState.equals("streaming")) {
            toast("The pendant is connected to Earshot already; it won't advertise while connected.");
        }
        Map<String, String> found = new LinkedHashMap<>();
        ParcelUuid omi = new ParcelUuid(PendantLink.AUDIO_SERVICE);
        ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult r) {
                String name = r.getDevice().getName();
                if (name == null && r.getScanRecord() != null) name = r.getScanRecord().getDeviceName();
                List<ParcelUuid> uuids = r.getScanRecord() == null ? null : r.getScanRecord().getServiceUuids();
                boolean isOmi = (name != null && name.toLowerCase(Locale.US).contains("omi"))
                        || (uuids != null && uuids.contains(omi));
                if (isOmi) found.put(r.getDevice().getAddress(), (name == null ? "Omi" : name) + "  " + r.getRssi() + " dBm");
            }
        };
        AlertDialog wait = new AlertDialog.Builder(this)
                .setMessage("Looking for your pendant for 10 seconds.\nClose the official Omi app first: "
                        + "a pendant connected to another app can't be found.")
                .setCancelable(false).show();
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanner.startScan(null, settings, cb);
        ui.postDelayed(() -> {
            scanner.stopScan(cb);
            wait.dismiss();
            showScanResults(found);
        }, 10_000);
    }

    private void showScanResults(Map<String, String> found) {
        if (found.isEmpty()) {
            new AlertDialog.Builder(this).setMessage("No pendant found. Make sure it's charged and on, "
                    + "and that the Omi app isn't connected to it.").setPositiveButton("OK", null).show();
            return;
        }
        List<String> addrs = new ArrayList<>(found.keySet());
        String[] labels = new String[addrs.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = found.get(addrs.get(i)) + "\n" + addrs.get(i);
        new AlertDialog.Builder(this).setTitle("Choose your pendant").setItems(labels, (d, i) -> {
            String a = addrs.get(i);
            prefs.setPendant(a, found.get(a).split("  ")[0]);
            toast("Pendant saved");
            if (Status.serviceRunning) RecorderService.start(this, RecorderService.ACTION_SETTINGS_CHANGED);
        }).show();
    }

    // ---- helpers ----

    /** Returns true if everything is already granted. */
    private boolean requestMissingPermissions() {
        List<String> missing = new ArrayList<>();
        for (String p : PERMS) if (!has(p)) missing.add(p);
        if (missing.isEmpty()) return true;
        requestPermissions(missing.toArray(new String[0]), 1);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        healService();
    }

    private boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout row(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(12);   // gap above Start/Stop and Save/Test server
        r.setLayoutParams(rowLp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        r.addView(a, lp);
        r.addView(b, new LinearLayout.LayoutParams(lp));
        return r;
    }

    private TextView header(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(20), 0, dp(4));
        return t;
    }

    private EditText edit(String hint, int variation) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        return e;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
