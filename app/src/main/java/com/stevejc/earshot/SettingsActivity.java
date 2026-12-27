package com.stevejc.earshot;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Everything you set once: pendant, server, options, battery.
 *
 * Server settings have a single "Test and save" button. Testing and saving used
 * to be two buttons, and a test that said "Server OK" without saving left the
 * app recording for days with nowhere to upload.
 */
@SuppressLint("MissingPermission")   // permissions are checked before use
public final class SettingsActivity extends Screen {

    // Views with an id keep what was typed when Android rebuilds the screen, e.g. on rotation.
    private static final int ID_URL = 1001;
    private static final int ID_TOKEN = 1002;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private TextView pendantLabel;
    private TextView serverLabel;
    private EditText url;
    private EditText token;
    private Button save;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = new Prefs(this);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        showSaved();
    }

    private void showSaved() {
        pendantLabel.setText(prefs.pendantAddress().isEmpty() ? "No pendant chosen"
                : prefs.pendantName() + " (" + prefs.pendantAddress() + ")");
        serverLabel.setText(prefs.serverSet() ? "Saved: " + prefs.serverUrl()
                : "Not set up. Recordings stay on this phone until it is.");
    }

    private View buildUi() {
        LinearLayout col = column("Settings");

        col.addView(header("Pendant"));
        pendantLabel = new TextView(this);
        col.addView(pendantLabel);
        col.addView(button("Find pendant", v -> scanForPendant()));

        col.addView(header("Server"));
        serverLabel = new TextView(this);
        col.addView(serverLabel);
        url = edit(ID_URL, "https://stt.example.com", InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(prefs.serverUrl());
        col.addView(url);
        token = edit(ID_TOKEN, "Upload token", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setText(prefs.token());
        col.addView(token);
        save = button("Test and save", v -> testAndSave());
        col.addView(save);

        col.addView(header("Options"));
        CheckBox wifi = new CheckBox(this);
        wifi.setText("Upload on Wi-Fi only (audio waits on the phone until then)");
        wifi.setChecked(prefs.wifiOnly());
        wifi.setOnCheckedChangeListener((b, on) -> {
            prefs.setWifiOnly(on);
            applyIfRecording();
        });
        col.addView(wifi);
        CheckBox micBox = new CheckBox(this);
        micBox.setText("Use the phone mic when the pendant is out of reach");
        micBox.setChecked(prefs.micFallback());
        micBox.setOnCheckedChangeListener((b, on) -> {
            prefs.setMicFallback(on);
            applyIfRecording();
        });
        col.addView(micBox);

        col.addView(header("Jarvis"));
        CheckBox wake = new CheckBox(this);
        wake.setText("Listen for \u201cHey Jarvis\u201d through the pendant (uses a little more battery)");
        wake.setChecked(prefs.wake());
        wake.setOnCheckedChangeListener((b, on) -> {
            if (on && !prefs.serverSet()) {
                b.setChecked(false);
                say("Set up the server first: that's where the model comes from.");
                return;
            }
            prefs.setWake(on);
            applyIfRecording();
        });
        col.addView(wake);

        col.addView(header("Battery"));
        col.addView(button("Let Earshot run unrestricted", v -> askBatteryExemption()));

        col.addView(header(""));
        col.addView(button("Done", v -> leave()));
        return scrolling(col);
    }

    private EditText edit(int id, String hint, int variation) {
        EditText e = new EditText(this);
        e.setId(id);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        return e;
    }

    private void applyIfRecording() {
        if (Status.serviceRunning) RecorderService.start(this, RecorderService.ACTION_SETTINGS_CHANGED);
    }

    // ---- server ----

    private void testAndSave() {
        String u, t;
        try {
            u = ServerAddress.clean(url.getText().toString());
            t = ServerAddress.cleanToken(token.getText().toString());
        } catch (IllegalArgumentException e) {
            say(e.getMessage());
            return;
        }
        url.setText(u);
        token.setText(t);
        save.setEnabled(false);
        save.setText("Testing\u2026");
        new Thread(() -> {
            Uploader.ServerTest r = Uploader.testServer(u, t);
            // Saved here rather than after the message below, so nothing can come in between.
            boolean stored = r.ok && prefs.setServer(u, t);
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                save.setEnabled(true);
                save.setText("Test and save");
                if (stored) {
                    saved("Connected, and saved.");
                } else if (r.ok) {
                    say("The server works, but Android couldn't store the settings. Is the phone's storage full?");
                } else {
                    new AlertDialog.Builder(this).setTitle("Not saved").setMessage(r.message)
                            .setPositiveButton("Go back", null)
                            .setNegativeButton("Save anyway", (d, w) -> {
                                if (prefs.setServer(u, t)) saved("Saved without a working test. Recordings wait until the server answers.");
                            }).show();
                }
            });
        }).start();
    }

    private void saved(String message) {
        showSaved();
        say(message);
        applyIfRecording();
    }

    private void say(String message) {
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null).show();
    }

    @Override
    public void onBackPressed() {
        leave();
    }

    /** Typed but not saved server settings get a question instead of vanishing. */
    private void leave() {
        boolean changed = !url.getText().toString().trim().equals(prefs.serverUrl())
                || !token.getText().toString().trim().equals(prefs.token());
        if (!changed) {
            finish();
            return;
        }
        new AlertDialog.Builder(this).setMessage("Your server changes aren't saved.")
                .setPositiveButton("Test and save", (d, w) -> testAndSave())
                .setNegativeButton("Discard", (d, w) -> finish()).show();
    }

    // ---- battery ----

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
            showSaved();
            applyIfRecording();
        }).show();
    }
}
