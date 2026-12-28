package com.stevejc.earshot;

/**
 * Decides where a spoken request starts and ends. Fed once per 80 ms with the
 * loudness and the wake score. A request starts shortly before the phrase (or at
 * the Ask Jarvis button) and ends after a pause. No Android in here.
 */
public final class CommandCapture {

    /** RESTARTED: the phrase was said again, so one request ended and the next began. */
    public enum Event { NONE, STARTED, ENDED, RESTARTED }

    static final long LEAD_MS = 2500;           // keeps "Hey Jarvis" itself, for the server to check
    static final long PAUSE_MS = 3500;          // this much quiet ends the request; 2 s cut people off mid-thought
    static final long PATIENCE_MS = 5000;       // time to begin talking
    static final long MAX_MS = 30_000;
    static final long AGAIN_MS = 1500;          // the phrase can't be repeated sooner than this
    static final double OVER_FLOOR_DB = 9;      // speech is at least this much louder than the room
    static final double UNDER_VOICE_DB = 12;    // and not this much quieter than the person asking: wind, others

    private final float threshold;
    private boolean active, spoke, byPhrase;
    private long startedAt, clipStart, lastSpeech;
    private double floor = -45;                 // the room's own loudness, tracked all the time
    private double voice = -90;                 // how loud this request is spoken
    private double smooth = -45;                // over about a quarter of a second, so a click isn't speech
    private long lastPhrase;

    public CommandCapture(float threshold) {
        this.threshold = threshold;
    }

    public boolean active() { return active; }

    /** Whether anything was said in this request; stays true for one started by the phrase. */
    public boolean spoke() { return spoke || byPhrase; }

    /** The room's own loudness in dB. */
    public double floor() { return floor; }

    /** When the clip should begin, in the same clock as the calls below. */
    public long clipStart() { return clipStart; }

    /** The Ask Jarvis button. */
    public void begin(long now) {
        start(now, now);
        byPhrase = false;
    }

    public void cancel() {
        active = false;
    }

    public Event accept(long now, double db, float score) {
        // The floor drops quickly to a quieter level and creeps up slowly, so talking doesn't raise it.
        floor = db < floor ? floor + (db - floor) * 0.3 : floor + Math.min(db - floor, 1) * 0.01;
        floor = Math.max(-70, Math.min(-25, floor));
        smooth += (db - smooth) * 0.4;
        if (!active) {
            if (score < threshold) return Event.NONE;
            start(now, now - LEAD_MS);
            voice = smooth;
            return Event.STARTED;
        }
        if (score >= threshold) {
            boolean again = now - lastPhrase > AGAIN_MS;
            lastPhrase = now;
            if (again) {
                start(now, now - LEAD_MS / 2);
                voice = smooth;
                return Event.RESTARTED;
            }
        }
        voice = Math.max(voice, smooth);
        if (smooth > floor + OVER_FLOOR_DB && smooth > voice - UNDER_VOICE_DB) {
            lastSpeech = now;
            if (now - startedAt > 240) spoke = true;
        }
        boolean over = now - startedAt >= MAX_MS
                || now - lastSpeech >= (spoke ? PAUSE_MS : PATIENCE_MS);
        if (!over) return Event.NONE;
        active = false;
        return Event.ENDED;
    }

    private void start(long now, long from) {
        active = true;
        spoke = false;
        byPhrase = true;
        startedAt = lastSpeech = lastPhrase = now;
        voice = -90;
        clipStart = from;
    }

    /** Loudness in dB below full scale. */
    public static double db(short[] pcm) {
        double sum = 0;
        for (short s : pcm) sum += (double) s * s;
        return 20 * Math.log10(Math.sqrt(sum / Math.max(1, pcm.length)) / 32768 + 1e-9);
    }
}
