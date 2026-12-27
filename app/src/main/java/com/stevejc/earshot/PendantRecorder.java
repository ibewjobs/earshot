package com.stevejc.earshot;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Turns the pendant's BLE notifications into chunk files. Opus is stored as Ogg
 * Opus without re-encoding; PCM and mu-law (old firmware) become WAV.
 *
 * A chunk closes when it reaches the chunk length, when no audio has arrived
 * for {@link #GAP_MILLIS} (so each file's start time stays accurate), or when
 * the connection drops. Call everything from one thread.
 */
public final class PendantRecorder implements Closeable {

    public static final long GAP_MILLIS = 3000;
    static final long MIN_CHUNK_BYTES = 1024;

    public interface Listener {
        void onChunkPublished(File file);
        void onError(String message, Exception e);
        /** Every audio frame, as received. */
        default void onFrame(int codec, byte[] frame, long time) {}
    }

    private final ChunkStore store;
    private final long chunkMillis;
    private final LongSupplier clock;
    private final Listener listener;
    private final OmiFrameAssembler assembler;

    private int codec = -1;
    private String deviceLabel = "";
    private File part;
    private OggOpusWriter ogg;
    private WavWriter wav;
    private long chunkStart;
    private long lastAudio = 0;
    private long frames = 0;

    public PendantRecorder(ChunkStore store, long chunkMillis, LongSupplier clock, Listener listener) {
        this.store = store;
        this.chunkMillis = chunkMillis;
        this.clock = clock;
        this.listener = listener;
        this.assembler = new OmiFrameAssembler(this::onFrame);
    }

    /** Codec id read from the pendant's codec characteristic. */
    public void setCodec(int codecId, String deviceLabel) {
        if (codecId != codec) closeChunk();
        this.codec = codecId;
        this.deviceLabel = deviceLabel == null ? "" : deviceLabel;
    }

    public static boolean isSupportedCodec(int id) {
        return id == 0 || id == 1 || id == 10 || id == 11 || id == 20 || id == 21;
    }

    public void onNotification(byte[] value) {
        if (!isSupportedCodec(codec)) return;
        lastAudio = clock.getAsLong();
        assembler.accept(value);
    }

    /** Call about once a second. */
    public void tick() {
        if (part == null) return;
        long now = clock.getAsLong();
        if (now - lastAudio > GAP_MILLIS || now - chunkStart >= chunkMillis) {
            assembler.flush();
            closeChunk();
        }
    }

    /** The connection dropped or recording stopped. */
    @Override
    public void close() {
        assembler.flush();
        closeChunk();
    }

    public long lastAudioMillis() {
        return lastAudio;
    }

    public long framesReceived() {
        return frames;
    }

    public long framesLost() {
        return assembler.lostCount();
    }

    public boolean chunkOpen() {
        return part != null;
    }

    private void onFrame(byte[] frame) {
        try {
            if (part == null) openChunk();
            frames++;
            listener.onFrame(codec, frame, lastAudio);
            switch (codec) {
                case 20:
                case 21:
                    ogg.writePacket(frame);
                    break;
                case 0:
                case 1:
                    wav.writePcm16(frame, 0, frame.length & ~1);
                    break;
                case 10:
                case 11:
                    wav.writeMulaw(frame, 0, frame.length);
                    break;
                default:
                    break;
            }
        } catch (IOException e) {
            listener.onError("writing pendant audio failed", e);
            closeChunk();
        }
    }

    private void openChunk() throws IOException {
        chunkStart = clock.getAsLong();
        boolean opus = codec == 20 || codec == 21;
        part = store.newPart("pendant", opus ? "ogg" : "wav", chunkStart);
        if (opus) {
            Map<String, String> tags = new LinkedHashMap<>();
            tags.put("SOURCE", "pendant");
            tags.put("START_UTC_MS", Long.toString(chunkStart));
            tags.put("CODEC_ID", Integer.toString(codec));
            if (!deviceLabel.isEmpty()) tags.put("DEVICE", deviceLabel);
            ogg = new OggOpusWriter(part, 16000, tags);
        } else {
            int rate = (codec == 1 || codec == 11) ? 8000 : 16000;
            wav = new WavWriter(part, rate);
        }
    }

    private void closeChunk() {
        File done = part;
        if (done == null) return;
        try {
            if (ogg != null) ogg.close();
            if (wav != null) wav.close();
        } catch (IOException e) {
            listener.onError("closing chunk failed", e);
        }
        ogg = null;
        wav = null;
        part = null;
        try {
            File published = store.publish(done, MIN_CHUNK_BYTES);
            if (published != null) listener.onChunkPublished(published);
        } catch (IOException e) {
            listener.onError("moving chunk to outbox failed", e);
        }
    }
}
