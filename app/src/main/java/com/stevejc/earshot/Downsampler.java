package com.stevejc.earshot;

/** Turns 48 kHz audio (what Android's Opus decoder gives) into the 16 kHz the detector needs. */
public final class Downsampler {

    private static final int TAPS = 63;
    private final int factor;
    private final float[] h = new float[TAPS];
    private final float[] line = new float[TAPS];
    private int phase = 0;

    public Downsampler(int fromRate) {
        if (fromRate % 16000 != 0) throw new IllegalArgumentException("can't convert from " + fromRate + " Hz");
        factor = fromRate / 16000;
        // Windowed sinc low-pass just under 8 kHz, so higher sounds don't fold into speech.
        double cut = 0.46 / factor, sum = 0;
        for (int i = 0; i < TAPS; i++) {
            double x = i - (TAPS - 1) / 2.0;
            double s = x == 0 ? 2 * cut : Math.sin(2 * Math.PI * cut * x) / (Math.PI * x);
            h[i] = (float) (s * (0.54 - 0.46 * Math.cos(2 * Math.PI * i / (TAPS - 1))));
            sum += h[i];
        }
        for (int i = 0; i < TAPS; i++) h[i] /= (float) sum;
    }

    /** Converts n samples of one channel; returns how many went into out. */
    public int run(short[] in, int n, short[] out) {
        if (factor == 1) {
            System.arraycopy(in, 0, out, 0, n);
            return n;
        }
        int k = 0;
        for (int i = 0; i < n; i++) {
            System.arraycopy(line, 1, line, 0, TAPS - 1);
            line[TAPS - 1] = in[i];
            if (++phase < factor) continue;
            phase = 0;
            float v = 0;
            for (int t = 0; t < TAPS; t++) v += h[t] * line[t];
            out[k++] = (short) Math.max(-32768, Math.min(32767, Math.round(v)));
        }
        return k;
    }
}
