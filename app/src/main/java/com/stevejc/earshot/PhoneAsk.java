package com.stevejc.earshot;

import android.content.Context;
import android.media.MediaRecorder;
import android.os.Handler;

import java.io.File;
import java.io.IOException;

/** The Ask Jarvis button when the pendant is away: one request through the phone's own mic. */
final class PhoneAsk {

    interface Listener {
        void onStarted();
        /** clip is null if nothing was said or the mic wouldn't start. */
        void onFinished(File clip, String error);
    }

    private static final long STEP_MS = 100;

    private final Context ctx;
    private final ChunkStore store;
    private final Handler h;
    private final Listener listener;
    private MediaRecorder recorder;
    private File part;
    private CommandCapture capture;

    PhoneAsk(Context ctx, ChunkStore store, Handler h, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.store = store;
        this.h = h;
        this.listener = listener;
    }

    boolean active() { return recorder != null; }

    void start() {
        long now = System.currentTimeMillis();
        part = store.newPart("ask", "ogg", now);
        MediaRecorder r = new MediaRecorder(ctx);
        try {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION);
            r.setOutputFormat(MediaRecorder.OutputFormat.OGG);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS);
            r.setAudioSamplingRate(16000);
            r.setAudioChannels(1);
            r.setAudioEncodingBitRate(32000);
            r.setOutputFile(part);
            r.prepare();
            r.start();
        } catch (IOException | RuntimeException e) {
            r.release();
            part.delete();
            listener.onFinished(null, "the phone's mic is busy");
            return;
        }
        recorder = r;
        capture = new CommandCapture(2f);
        capture.begin(now);
        listener.onStarted();
        h.postDelayed(this::step, STEP_MS);
    }

    private void step() {
        if (recorder == null) return;
        double db = 20 * Math.log10(Math.max(1, recorder.getMaxAmplitude()) / 32768.0) - 10;   // peak to roughly average
        if (capture.accept(System.currentTimeMillis(), db, 0) == CommandCapture.Event.ENDED) finish();
        else h.postDelayed(this::step, STEP_MS);
    }

    void finish() {
        if (recorder == null) return;
        MediaRecorder r = recorder;
        recorder = null;
        File clip = null;
        try {
            r.stop();
            if (capture.spoke()) clip = store.publish(part, 200);
        } catch (IOException | RuntimeException e) {
            // nothing usable was recorded
        } finally {
            r.release();
            part.delete();   // gone already if it was published
        }
        listener.onFinished(clip, null);
    }
}
