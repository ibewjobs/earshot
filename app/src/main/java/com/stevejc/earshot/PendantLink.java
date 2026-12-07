package com.stevejc.earshot;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.SystemClock;

import java.util.UUID;

/**
 * Bluetooth link to the Omi pendant. Connects by saved address, sets up the
 * audio stream (MTU, codec, notifications) and keeps reconnecting forever.
 *
 * Reconnection follows Omi's own Android app: a direct connect first, then
 * Android's background autoConnect, with the attempt restarted every two
 * minutes because autoConnect can stall. No bonding (Omi doesn't use it).
 *
 * Every GATT callback is moved onto {@code handler}, so all state lives on one
 * thread with the rest of the service.
 */
@SuppressLint("MissingPermission")   // checked in hasPermission() before any Bluetooth call
public final class PendantLink {

    public static final UUID AUDIO_SERVICE = UUID.fromString("19b10000-e8f2-537e-4f6c-d104768a1214");
    static final UUID AUDIO_DATA = UUID.fromString("19b10001-e8f2-537e-4f6c-d104768a1214");
    static final UUID AUDIO_CODEC = UUID.fromString("19b10002-e8f2-537e-4f6c-d104768a1214");
    static final UUID BATTERY_SERVICE = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");
    static final UUID BATTERY_LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb");
    static final UUID TIME_SERVICE = UUID.fromString("19b10030-e8f2-537e-4f6c-d104768a1214");
    static final UUID TIME_WRITE = UUID.fromString("19b10031-e8f2-537e-4f6c-d104768a1214");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final long STEP_TIMEOUT_MS = 15_000;
    private static final long RESTART_ATTEMPT_MS = 120_000;

    public interface Listener {
        /** The pendant is streaming; codec is the value of its codec characteristic. */
        void onReady(int codec);
        /** One audio notification, header included. */
        void onAudio(byte[] value);
        void onBattery(int percent);
        /** Stream lost; the link is already trying to reconnect. */
        void onDisconnected();
        void onState(String human);
    }

    private enum Step { IDLE, CONNECTING, MTU, DISCOVER, TIME_SYNC, CODEC, AUDIO_NOTIFY, BATTERY_READ, BATTERY_NOTIFY, READY }

    private final Context ctx;
    private final Handler handler;
    private final Listener listener;
    private String address = "";
    private BluetoothGatt gatt;
    private Step step = Step.IDLE;
    private long stepStarted = 0;
    private long attemptStarted = 0;
    private boolean nextAuto = false;
    private boolean running = false;
    private int codec = -1;
    private long readySince = 0;
    private BluetoothGattCharacteristic batteryChar;

    public PendantLink(Context ctx, Handler handler, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.handler = handler;
        this.listener = listener;
    }

    public void start(String address) {
        this.address = address == null ? "" : address;
        running = true;
        nextAuto = false;
        connect();
    }

    public void stop() {
        running = false;
        closeGatt();
        step = Step.IDLE;
    }

    public boolean isReady() {
        return step == Step.READY;
    }

    /** Wall-clock time the current stream became ready. */
    public long readySinceMillis() {
        return readySince;
    }

    /** Call about once a second from the handler thread. */
    public void tick() {
        if (!running) return;
        long now = SystemClock.elapsedRealtime();
        if (step == Step.IDLE) {
            if (now - attemptStarted > 10_000) connect();
            return;
        }
        boolean setupStep = step != Step.READY && step != Step.CONNECTING;
        if (setupStep && now - stepStarted > STEP_TIMEOUT_MS) {
            listener.onState("setup stalled at " + step + ", retrying");
            restart(true);
        } else if (step == Step.CONNECTING && now - attemptStarted > RESTART_ATTEMPT_MS) {
            restart(!nextAuto);   // alternate direct and background attempts
        }
    }

    /** Drop the link and reconnect, e.g. when the pendant is connected but sending nothing. */
    public void restart(boolean auto) {
        boolean wasReady = step == Step.READY;
        closeGatt();
        step = Step.IDLE;
        if (wasReady) listener.onDisconnected();
        nextAuto = auto;
        if (running) handler.postDelayed(this::connect, 1000);
    }

    private boolean hasPermission() {
        return ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void connect() {
        if (!running || gatt != null) return;
        attemptStarted = SystemClock.elapsedRealtime();
        if (address.isEmpty()) {
            listener.onState("no pendant chosen");
            return;
        }
        if (!hasPermission()) {
            listener.onState("Bluetooth permission needed");
            return;
        }
        BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            listener.onState("Bluetooth is off");
            return;
        }
        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(address);
        } catch (IllegalArgumentException e) {
            listener.onState("saved pendant address is invalid");
            return;
        }
        boolean auto = nextAuto;
        nextAuto = true;   // after the first direct try, fall back to background reconnects
        setStep(Step.CONNECTING);
        listener.onState(auto ? "waiting for pendant" : "connecting");
        gatt = device.connectGatt(ctx, auto, callback, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) {
            step = Step.IDLE;
            listener.onState("connect failed, retrying");
        }
    }

    private void closeGatt() {
        if (gatt != null) {
            try {
                gatt.disconnect();
                gatt.close();
            } catch (Exception ignored) {
            }
            gatt = null;
        }
        batteryChar = null;
    }

    private void setStep(Step s) {
        step = s;
        stepStarted = SystemClock.elapsedRealtime();
    }

    private void fail(String why) {
        listener.onState(why + ", retrying");
        restart(true);
    }

    // ---- setup sequence, all on the handler thread ----

    private void onConnected(BluetoothGatt g) {
        setStep(Step.MTU);
        listener.onState("connected, setting up");
        if (!g.requestMtu(512)) onMtuDone(g);
    }

    private void onMtuDone(BluetoothGatt g) {
        setStep(Step.DISCOVER);
        if (!g.discoverServices()) fail("service discovery refused");
    }

    private void onDiscovered(BluetoothGatt g) {
        BluetoothGattService audio = g.getService(AUDIO_SERVICE);
        if (audio == null) {
            fail("this device has no Omi audio service");
            return;
        }
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        BluetoothGattService battery = g.getService(BATTERY_SERVICE);
        batteryChar = battery == null ? null : battery.getCharacteristic(BATTERY_LEVEL);
        syncTime(g);
    }

    /**
     * Sets the pendant's clock, as Omi's app does on every connect. Without it
     * the pendant blinks red and can't timestamp audio it stores on its own.
     * Format: UTC seconds, 4 bytes little-endian.
     */
    private void syncTime(BluetoothGatt g) {
        BluetoothGattService ts = g.getService(TIME_SERVICE);
        BluetoothGattCharacteristic w = ts == null ? null : ts.getCharacteristic(TIME_WRITE);
        if (w != null) {
            long secs = System.currentTimeMillis() / 1000;
            byte[] v = {(byte) secs, (byte) (secs >>> 8), (byte) (secs >>> 16), (byte) (secs >>> 24)};
            setStep(Step.TIME_SYNC);
            if (g.writeCharacteristic(w, v, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                    == BluetoothStatusCodes.SUCCESS) {
                return;   // continues in onCharacteristicWrite
            }
        }
        readCodec(g);
    }

    private void readCodec(BluetoothGatt g) {
        BluetoothGattService audio = g.getService(AUDIO_SERVICE);
        BluetoothGattCharacteristic codecChar = audio.getCharacteristic(AUDIO_CODEC);
        setStep(Step.CODEC);
        if (codecChar == null || !g.readCharacteristic(codecChar)) {
            codec = 1;   // firmware older than 1.0.3: PCM 8 kHz, per Omi's app
            enableAudio(g);
        }
    }

    private void onCodec(BluetoothGatt g, byte[] value) {
        codec = (value != null && value.length > 0) ? (value[0] & 0xFF) : 1;
        enableAudio(g);
    }

    private void enableAudio(BluetoothGatt g) {
        BluetoothGattCharacteristic data = g.getService(AUDIO_SERVICE).getCharacteristic(AUDIO_DATA);
        if (data == null) {
            fail("pendant has no audio characteristic");
            return;
        }
        setStep(Step.AUDIO_NOTIFY);
        if (!enableNotify(g, data)) fail("could not turn on audio notifications");
    }

    private void onAudioEnabled(BluetoothGatt g) {
        if (batteryChar != null) {
            setStep(Step.BATTERY_READ);
            if (g.readCharacteristic(batteryChar)) return;
        }
        ready();
    }

    private void onBatteryRead(BluetoothGatt g, byte[] value) {
        if (value != null && value.length > 0) listener.onBattery(value[0] & 0xFF);
        setStep(Step.BATTERY_NOTIFY);
        // Firmware before 1.5 has no battery notifications; failure here is harmless.
        if (!enableNotify(g, batteryChar)) ready();
    }

    private void ready() {
        setStep(Step.READY);
        readySince = System.currentTimeMillis();
        listener.onState("streaming");
        listener.onReady(codec);
    }

    private boolean enableNotify(BluetoothGatt g, BluetoothGattCharacteristic c) {
        if (!g.setCharacteristicNotification(c, true)) return false;
        BluetoothGattDescriptor d = c.getDescriptor(CCCD);
        if (d == null) return false;
        return g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
    }

    // ---- GATT callbacks: hop onto the handler thread, ignore stale connections ----

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            handler.post(() -> {
                if (g != gatt) return;
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    onConnected(g);
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    listener.onState("pendant disconnected (status " + status + ")");
                    restart(true);
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            handler.post(() -> {
                if (g == gatt && step == Step.MTU) onMtuDone(g);
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            handler.post(() -> {
                if (g != gatt || step != Step.DISCOVER) return;
                if (status == BluetoothGatt.GATT_SUCCESS) onDiscovered(g);
                else fail("service discovery failed (" + status + ")");
            });
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value, int status) {
            handler.post(() -> {
                if (g != gatt) return;
                boolean ok = status == BluetoothGatt.GATT_SUCCESS;
                if (step == Step.CODEC && AUDIO_CODEC.equals(c.getUuid())) {
                    onCodec(g, ok ? value : null);
                } else if (step == Step.BATTERY_READ && BATTERY_LEVEL.equals(c.getUuid())) {
                    onBatteryRead(g, ok ? value : null);
                }
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            handler.post(() -> {
                // A failed clock write isn't fatal: recording works without it.
                if (g == gatt && step == Step.TIME_SYNC && TIME_WRITE.equals(c.getUuid())) readCodec(g);
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            handler.post(() -> {
                if (g != gatt) return;
                UUID ch = d.getCharacteristic().getUuid();
                if (step == Step.AUDIO_NOTIFY && AUDIO_DATA.equals(ch)) {
                    if (status == BluetoothGatt.GATT_SUCCESS) onAudioEnabled(g);
                    else fail("audio notifications refused (" + status + ")");
                } else if (step == Step.BATTERY_NOTIFY && BATTERY_LEVEL.equals(ch)) {
                    ready();
                }
            });
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            // value is a fresh array per notification on Android 13+, safe to hand over.
            UUID id = c.getUuid();
            handler.post(() -> {
                if (g != gatt) return;
                if (AUDIO_DATA.equals(id)) {
                    if (step == Step.READY || step == Step.BATTERY_READ || step == Step.BATTERY_NOTIFY) {
                        listener.onAudio(value);
                    }
                } else if (BATTERY_LEVEL.equals(id) && value.length > 0) {
                    listener.onBattery(value[0] & 0xFF);
                }
            });
        }
    };
}
