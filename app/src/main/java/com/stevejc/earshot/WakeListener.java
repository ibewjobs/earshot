package com.stevejc.earshot;

import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Listens along with the pendant's audio for "Hey Jarvis" and cuts the request
 * out as its own small file, from the original packets. Runs on its own thread,
 * so slow moments here never hold up recording. Without a model it only serves
 * the Ask Jarvis button, and decodes nothing until that's tapped.
 */
final class WakeListener {

    /** Called on the listener's own thread. */
    interface Listener {
        void onStarted(boolean byButton);
        /** clip is null if nothing was said. */
        void onFinished(File clip);
        void onError(String message, Exception e);
    }

    private static final long KEEP_MS = 5000;

    private static final class Packet {
        final byte[] data;
        final long time;
        Packet(byte[] data, long time) { this.data = data; this.time = time; }
    }

    private final ChunkStore store;
    private final Listener listener;
    private final HandlerThread thread = new HandlerThread("earshot-wake");
    private final Handler h;

    private final ArrayDeque<Packet> recent = new ArrayDeque<>();
    private WakeDetector detector;
    private WakeStream stream = new WakeStream(null, new CommandCapture(2f));
    private OpusPcm decoder;
    private long now;
    private File part;
    private OggOpusWriter out;

    WakeListener(ChunkStore store, Listener listener) {
        this.store = store;
        this.listener = listener;
        thread.start();
        h = new Handler(thread.getLooper());
    }

    /** Loads the model in dir, or drops it when dir is null. */
    void useModel(File dir) {
        h.post(() -> {
            WakeDetector old = detector;
            detector = null;
            try {
                if (dir != null) {
                    detector = new WakeDetector(new File(dir, WakeModel.MEL), new File(dir, WakeModel.EMB), new File(dir, WakeModel.WORD));
                }
                Status.wakeState = dir == null ? "off" : "listening";
            } catch (Exception | LinkageError e) {
                Status.wakeState = "couldn't start";
                listener.onError("Hey Jarvis couldn't start", e instanceof Exception ? (Exception) e : new IOException(e.toString()));
            }
            finish(true);
            stream = detector == null ? new WakeStream(null, new CommandCapture(2f))
                    : new WakeStream(detector::accept, new CommandCapture(WakeModel.threshold(dir)));
            if (old != null) old.close();
        });
    }

    /** One audio frame from the pendant. */
    void frame(int codec, byte[] data, long time) {
        if (codec != 20 && codec != 21) return;
        h.post(() -> onFrame(new Packet(data, time)));
    }

    /** The Ask Jarvis button: starts a request, or sends the one in progress. */
    void button() {
        h.post(() -> {
            if (stream.capture().active()) {
                finish(true);
                return;
            }
            now = System.currentTimeMillis();
            stream.capture().begin(now);
            open("ask");
            listener.onStarted(true);
        });
    }

    /** The pendant went away: send what there is. */
    void disconnected() {
        h.post(() -> {
            finish(true);
            recent.clear();
            closeDecoder();
        });
    }

    void stop() {
        h.post(() -> {
            finish(true);
            closeDecoder();
            if (detector != null) detector.close();
            detector = null;
            thread.quitSafely();
        });
    }

    private void onFrame(Packet p) {
        recent.addLast(p);
        while (!recent.isEmpty() && p.time - recent.getFirst().time > KEEP_MS) recent.removeFirst();
        if (out != null) write(p);
        if (detector == null && !stream.capture().active()) {
            if (decoder != null) closeDecoder();
            return;
        }
        now = p.time;
        try {
            if (decoder == null) decoder = new OpusPcm(this::onPcm);
            decoder.decode(p.data);
        } catch (IOException | RuntimeException e) {
            listener.onError("listening for Hey Jarvis failed", e);
            closeDecoder();
        }
    }

    private void onPcm(short[] pcm, int n) {
        CommandCapture.Event e;
        try {
            e = stream.accept(pcm, n, now);
        } catch (Exception x) {
            throw new RuntimeException(x);
        }
        switch (e) {
            case STARTED:
                open("jarvis");
                listener.onStarted(false);
                break;
            case RESTARTED:
                finish(false);
                open("jarvis");
                listener.onStarted(false);
                break;
            case ENDED:
                finish(false);
                break;
            default:
                break;
        }
    }

    private void open(String source) {
        long from = stream.capture().clipStart();
        try {
            part = store.newPart(source, "ogg", from);
            Map<String, String> tags = new LinkedHashMap<>();
            tags.put("SOURCE", "pendant");
            tags.put("START_UTC_MS", Long.toString(from));
            out = new OggOpusWriter(part, 16000, tags);
            for (Packet p : recent) if (p.time >= from) write(p);
        } catch (IOException e) {
            listener.onError("couldn't keep the request", e);
            out = null;
        }
    }

    private void write(Packet p) {
        try {
            out.writePacket(p.data);
        } catch (IOException e) {
            listener.onError("writing the request failed", e);
        }
    }

    private void finish(boolean cancel) {
        boolean said = stream.capture().spoke();
        if (cancel) stream.capture().cancel();
        if (out == null) return;
        File clip = null;
        try {
            out.close();
            if (said) clip = store.publish(part, 200);
            else part.delete();
        } catch (IOException e) {
            listener.onError("finishing the request failed", e);
        }
        out = null;
        part = null;
        listener.onFinished(clip);
    }

    private void closeDecoder() {
        if (decoder != null) decoder.close();
        decoder = null;
    }
}
