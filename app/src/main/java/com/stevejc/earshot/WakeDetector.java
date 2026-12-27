package com.stevejc.earshot;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.Closeable;
import java.io.File;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.Random;

/**
 * Scores live audio for a wake phrase with openWakeWord's three small models
 * (https://github.com/dscripka/openWakeWord): audio to mel spectrogram, to
 * speech embedding, to a 0..1 score every 80 ms. Follows its Python streaming
 * code step by step; tools/wake-test checks that the scores match.
 * No Android in here. Use from one thread.
 */
public final class WakeDetector implements Closeable {

    public static final int CHUNK = 1280;            // 80 ms at 16 kHz
    private static final int OVERLAP = 480;          // the spectrogram looks 30 ms back
    private static final int MEL = 32, MEL_FRAMES = 76;
    private static final int EMB = 96, EMB_FRAMES = 16;
    private static final int WARM_UP = 5;            // scores before this mean nothing

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession mel, emb, word;
    private final String melIn, embIn, wordIn;

    private final float[] tail = new float[OVERLAP];
    private int tailLen;
    private final float[] melBuf = new float[MEL_FRAMES * MEL];
    private final float[] embBuf = new float[EMB_FRAMES * EMB];
    private int seen;

    public WakeDetector(File melModel, File embModel, File wordModel) throws OrtException {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(1);
        o.setInterOpNumThreads(1);
        mel = env.createSession(melModel.getPath(), o);
        emb = env.createSession(embModel.getPath(), o);
        word = env.createSession(wordModel.getPath(), o);
        melIn = mel.getInputNames().iterator().next();
        embIn = emb.getInputNames().iterator().next();
        wordIn = word.getInputNames().iterator().next();
        reset();
    }

    /** Forgets everything heard so far. Like the original, starts from faint noise rather than nothing. */
    public void reset() throws OrtException {
        clearAudio();
        Random r = new Random(1);
        short[] noise = new short[CHUNK];
        for (int i = 0; i < EMB_FRAMES + 10; i++) {
            for (int j = 0; j < CHUNK; j++) noise[j] = (short) (r.nextInt(2000) - 1000);
            features(noise);
        }
        clearAudio();
        seen = 0;
    }

    private void clearAudio() {
        tailLen = 0;
        java.util.Arrays.fill(melBuf, 1f);
    }

    /** Takes the next 80 ms of 16 kHz audio; returns how much it sounds like the phrase just ended. */
    public float accept(short[] chunk) throws OrtException {
        features(chunk);
        float[] out = run(word, wordIn, embBuf, new long[]{1, EMB_FRAMES, EMB});
        return ++seen <= WARM_UP ? 0f : out[0];
    }

    private void features(short[] chunk) throws OrtException {
        if (chunk.length != CHUNK) throw new IllegalArgumentException("need " + CHUNK + " samples");
        float[] in = new float[tailLen + CHUNK];
        System.arraycopy(tail, 0, in, 0, tailLen);
        for (int i = 0; i < CHUNK; i++) in[tailLen + i] = chunk[i];
        System.arraycopy(in, in.length - OVERLAP, tail, 0, OVERLAP);
        tailLen = OVERLAP;

        float[] m = run(mel, melIn, in, new long[]{1, in.length});
        for (int i = 0; i < m.length; i++) m[i] = m[i] / 10f + 2f;
        push(melBuf, m);
        push(embBuf, run(emb, embIn, melBuf, new long[]{1, MEL_FRAMES, MEL, 1}));
    }

    /** Shifts the buffer left and puts the new values at its end. */
    private static void push(float[] buf, float[] add) {
        System.arraycopy(buf, add.length, buf, 0, buf.length - add.length);
        System.arraycopy(add, 0, buf, buf.length - add.length, add.length);
    }

    private float[] run(OrtSession s, String input, float[] data, long[] shape) throws OrtException {
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape);
             OrtSession.Result r = s.run(Collections.singletonMap(input, t))) {
            FloatBuffer b = ((OnnxTensor) r.get(0)).getFloatBuffer();
            float[] out = new float[b.remaining()];
            b.get(out);
            return out;
        }
    }

    @Override
    public void close() {
        try {
            mel.close();
            emb.close();
            word.close();
        } catch (OrtException ignored) {
            // nothing left to do with it
        }
    }
}
