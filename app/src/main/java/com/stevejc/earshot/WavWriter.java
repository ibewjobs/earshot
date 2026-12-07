package com.stevejc.earshot;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * 16-bit mono WAV writer, used only for pendants on old firmware that send PCM
 * or mu-law instead of Opus. The header's sizes are patched on close; a file
 * left open by a crash is repaired by {@link #repair(File)}.
 */
public final class WavWriter implements Closeable {

    private final RandomAccessFile out;
    private final int sampleRate;
    private long dataBytes = 0;
    private boolean closed = false;

    public WavWriter(File file, int sampleRate) throws IOException {
        this.sampleRate = sampleRate;
        out = new RandomAccessFile(file, "rw");
        out.setLength(0);
        out.write(header(sampleRate, 0));
    }

    /** Little-endian 16-bit PCM bytes. */
    public void writePcm16(byte[] data, int off, int len) throws IOException {
        out.write(data, off, len);
        dataBytes += len;
    }

    /** G.711 mu-law bytes, expanded to 16-bit PCM. */
    public void writeMulaw(byte[] data, int off, int len) throws IOException {
        byte[] pcm = new byte[len * 2];
        for (int i = 0; i < len; i++) {
            short s = mulawToLinear(data[off + i]);
            pcm[2 * i] = (byte) s;
            pcm[2 * i + 1] = (byte) (s >> 8);
        }
        writePcm16(pcm, 0, pcm.length);
    }

    public double seconds() {
        return dataBytes / 2.0 / sampleRate;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            out.seek(0);
            out.write(header(sampleRate, dataBytes));
            out.getFD().sync();
        } finally {
            out.close();
        }
    }

    /** Fixes the header of a WAV file whose writer never closed. */
    public static void repair(File file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
            if (f.length() < 44) return;
            byte[] h = new byte[44];
            f.readFully(h);
            int rate = (h[24] & 0xFF) | (h[25] & 0xFF) << 8 | (h[26] & 0xFF) << 16 | (h[27] & 0xFF) << 24;
            long data = (f.length() - 44) & ~1L;
            f.seek(0);
            f.write(header(rate, data));
        }
    }

    static byte[] header(int rate, long dataBytes) {
        byte[] h = new byte[44];
        put(h, 0, "RIFF");
        putInt(h, 4, (int) (36 + dataBytes));
        put(h, 8, "WAVE");
        put(h, 12, "fmt ");
        putInt(h, 16, 16);
        h[20] = 1;                         // PCM
        h[22] = 1;                         // mono
        putInt(h, 24, rate);
        putInt(h, 28, rate * 2);           // byte rate
        h[32] = 2;                         // block align
        h[34] = 16;                        // bits per sample
        put(h, 36, "data");
        putInt(h, 40, (int) dataBytes);
        return h;
    }

    public static short mulawToLinear(byte b) {
        int u = ~b & 0xFF;
        int t = ((u & 0x0F) << 3) + 0x84;
        t <<= (u & 0x70) >> 4;
        return (short) ((u & 0x80) != 0 ? 0x84 - t : t - 0x84);
    }

    private static void put(byte[] b, int off, String s) {
        for (int i = 0; i < 4; i++) b[off + i] = (byte) s.charAt(i);
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }
}
