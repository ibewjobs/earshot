package com.stevejc.earshot;

import java.util.ArrayDeque;

/**
 * Live 16 kHz audio in, request starts and ends out. Rests the detector while
 * it's quiet, to save battery, and replays the last moments when sound returns,
 * so the start of the phrase isn't lost. No Android in here. One thread.
 */
public final class WakeStream {

    /** Scores 80 ms of audio; {@link WakeDetector#accept}. */
    public interface Scorer {
        float score(short[] chunk) throws Exception;
    }

    static final double OVER_FLOOR_DB = 8;      // quieter than this over the room's own hiss counts as quiet
    static final double LOUD_DB = -38;          // never rest above this, whatever the room is like
    static final int REST_AFTER = 25;           // 2 s of quiet
    static final int REPLAY = 25;               // 2 s: all the detector looks back on

    private final Scorer scorer;                // null: only the Ask Jarvis button starts a request
    private final CommandCapture capture;
    private final short[] chunk = new short[WakeDetector.CHUNK];
    private int filled = 0;
    private final ArrayDeque<short[]> held = new ArrayDeque<>();
    private int quiet = 0;
    private boolean lastLoud = false;
    private long scored = 0, chunks = 0;
    private float lastScore = 0;

    public WakeStream(Scorer scorer, CommandCapture capture) {
        this.scorer = scorer;
        this.capture = capture;
    }

    public CommandCapture capture() { return capture; }
    public float lastScore() { return lastScore; }

    /** Share of the audio the detector actually worked on. */
    public double workShare() { return chunks == 0 ? 0 : (double) scored / chunks; }

    /** Adds n samples heard up to the moment now. Returns the last thing that happened, if anything did. */
    public CommandCapture.Event accept(short[] pcm, int n, long now) throws Exception {
        CommandCapture.Event event = CommandCapture.Event.NONE;
        for (int i = 0; i < n; i++) {
            chunk[filled++] = pcm[i];
            if (filled < chunk.length) continue;
            filled = 0;
            CommandCapture.Event e = one(now - (n - 1 - i) / 16);
            if (e != CommandCapture.Event.NONE) event = e;
        }
        return event;
    }

    private CommandCapture.Event one(long now) throws Exception {
        double db = CommandCapture.db(chunk);
        chunks++;
        float score = 0;
        if (scorer != null) {
            // Sound counts once it lasts two chunks: single clicks and rustles don't wake the detector.
            boolean loud = db > LOUD_DB || db > capture.floor() + OVER_FLOOR_DB;
            quiet = loud && lastLoud ? 0 : quiet + 1;
            lastLoud = loud;
            if (quiet > REST_AFTER) {
                held.addLast(chunk.clone());
                if (held.size() > REPLAY) held.removeFirst();
            } else {
                while (!held.isEmpty()) {
                    score = Math.max(score, scorer.score(held.removeFirst()));
                    scored++;
                }
                score = Math.max(score, scorer.score(chunk));
                scored++;
            }
            lastScore = score;
        }
        return capture.accept(now, db, score);
    }
}
