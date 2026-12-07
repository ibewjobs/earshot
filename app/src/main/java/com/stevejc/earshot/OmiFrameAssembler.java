package com.stevejc.earshot;

import java.io.ByteArrayOutputStream;

/**
 * Rebuilds audio frames from the pendant's BLE notifications.
 *
 * Each notification starts with a 3-byte header: a 16-bit little-endian packet
 * counter (wraps at 65535) and a 1-byte index of this piece within the frame.
 * Index 0 starts a frame; higher indexes continue it. With Opus and a large MTU
 * every frame arrives in one notification, so a frame is emitted as soon as the
 * next one starts. Same rules as Omi's own app (WavBytesUtil.storeFramePacket),
 * plus correct handling of the counter wrapping from 65535 to 0.
 *
 * Not thread-safe: feed it from one thread.
 */
public final class OmiFrameAssembler {

    public interface Sink {
        void onFrame(byte[] frame);
    }

    private final Sink sink;
    private int lastPacket = -1;
    private int lastIndex = -1;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream(512);
    private long lostCount = 0;

    public OmiFrameAssembler(Sink sink) {
        this.sink = sink;
    }

    public void accept(byte[] value) {
        if (value == null || value.length < 3) return;
        int packet = (value[0] & 0xFF) | ((value[1] & 0xFF) << 8);
        int index = value[2] & 0xFF;

        if (lastPacket == -1) {
            if (index != 0) return;          // wait for the start of a frame
            startFrame(packet, value);
            return;
        }

        boolean nextPacket = packet == ((lastPacket + 1) & 0xFFFF);
        boolean indexOk = index == 0 || index == lastIndex + 1;
        if (!nextPacket || !indexOk) {
            lostCount++;
            lastPacket = -1;
            pending.reset();
            if (index == 0) startFrame(packet, value);   // resync immediately
            return;
        }

        if (index == 0) {
            emitPending();
            startFrame(packet, value);
            return;
        }

        pending.write(value, 3, value.length - 3);
        lastPacket = packet;
        lastIndex = index;
    }

    /** Emits the frame in progress, e.g. when the connection drops or a chunk closes. */
    public void flush() {
        if (lastPacket != -1) emitPending();
        lastPacket = -1;
        lastIndex = -1;
    }

    public long lostCount() {
        return lostCount;
    }

    private void startFrame(int packet, byte[] value) {
        pending.reset();
        pending.write(value, 3, value.length - 3);
        lastPacket = packet;
        lastIndex = 0;
    }

    private void emitPending() {
        if (pending.size() > 0) sink.onFrame(pending.toByteArray());
        pending.reset();
    }
}
