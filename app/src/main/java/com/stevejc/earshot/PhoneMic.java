package com.stevejc.earshot;

import android.content.Context;
import android.media.MediaRecorder;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;

/**
 * Fallback recording from the phone's own microphone: 16 kHz mono Opus in Ogg,
 * the same format the pendant produces, written by Android's MediaRecorder in
 * chunks of the configured length. Call from the service's handler thread.
 */
public final class PhoneMic {

    public interface Listener {
        void onChunkPublished(File file);
        void onError(String message, Exception e);
    }

    private final Context ctx;
    private final ChunkStore store;
    private final long chunkMillis;
    private final Listener listener;

    private MediaRecorder recorder;
    private File part;
    private long started;
    private int failures = 0;
    private long retryAt = 0;

    public PhoneMic(Context ctx, ChunkStore store, long chunkMillis, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.store = store;
        this.chunkMillis = chunkMillis;
        this.listener = listener;
    }

    public boolean isRecording() {
        return recorder != null;
    }

    /** Starts recording if it isn't already. Returns false if it couldn't. */
    public boolean start() {
        if (recorder != null) return true;
        if (SystemClock.elapsedRealtime() < retryAt) return false;
        long now = System.currentTimeMillis();
        File f = store.newPart("phone", "ogg", now);
        MediaRecorder r = new MediaRecorder(ctx);
        try {
            // VOICE_RECOGNITION skips the heavy processing meant for calls, which suits speech-to-text.
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION);
            r.setOutputFormat(MediaRecorder.OutputFormat.OGG);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS);
            r.setAudioSamplingRate(16000);
            r.setAudioChannels(1);
            r.setAudioEncodingBitRate(24000);
            r.setOutputFile(f);
            r.setOnErrorListener((mr, what, extra) ->
                    listener.onError("phone mic error " + what + "/" + extra, null));
            r.prepare();
            r.start();
        } catch (IOException | RuntimeException e) {
            r.release();
            f.delete();
            failures++;
            // Back off: 5 s, 10 s, 20 s ... up to 5 minutes (e.g. during a phone call).
            retryAt = SystemClock.elapsedRealtime() + Math.min(300_000L, 5_000L << Math.min(failures - 1, 6));
            listener.onError("phone mic could not start", e);
            return false;
        }
        recorder = r;
        part = f;
        started = SystemClock.elapsedRealtime();
        failures = 0;
        return true;
    }

    /** Call about once a second: rolls over to a new file at the chunk length. */
    public void tick() {
        if (recorder != null && SystemClock.elapsedRealtime() - started >= chunkMillis) {
            stop();
            start();
        }
    }

    public void stop() {
        if (recorder == null) return;
        MediaRecorder r = recorder;
        File f = part;
        recorder = null;
        part = null;
        boolean ok = true;
        try {
            r.stop();
        } catch (RuntimeException e) {
            ok = false;   // stop() throws when nothing was recorded
        } finally {
            r.release();
        }
        if (!ok) {
            f.delete();
            return;
        }
        try {
            File published = store.publish(f, 1024);
            if (published != null) listener.onChunkPublished(published);
        } catch (IOException e) {
            listener.onError("moving phone chunk to outbox failed", e);
        }
    }
}
