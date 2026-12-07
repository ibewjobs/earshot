package com.stevejc.earshot;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Writes raw Opus packets into a standard Ogg Opus file (RFC 7845) that ffmpeg,
 * Whisper tooling and media players read directly. No re-encoding: the pendant's
 * packets are stored as they arrived.
 *
 * Pages are written to disk about once a second, so a crash loses at most that
 * much; a file cut off mid-page still decodes up to the last complete page.
 */
public final class OggOpusWriter implements Closeable {

    private static final int MAX_SEGMENTS = 255;
    private static final int FLUSH_SAMPLES = 48000;   // ~1 s of audio per page

    private final FileOutputStream out;
    private final int serial;
    private int sequence = 0;
    private long granule = 0;           // 48 kHz samples written so far
    private long pageStartGranule = 0;
    private final List<byte[]> pagePackets = new ArrayList<>();
    private int pageSegments = 0;
    private long packets = 0;
    private long skipped = 0;
    private boolean closed = false;

    public OggOpusWriter(File file, int inputSampleRate, Map<String, String> tags) throws IOException {
        out = new FileOutputStream(file);
        serial = new Random().nextInt();
        writePage(List.of(opusHead(inputSampleRate)), 0, 0x02);
        writePage(List.of(opusTags(tags)), 0, 0x00);
    }

    /** Adds one Opus packet. Malformed packets are skipped and counted. */
    public void writePacket(byte[] packet) throws IOException {
        if (closed) throw new IOException("writer closed");
        int samples = OpusToc.samples48k(packet);
        if (samples <= 0) {
            skipped++;
            return;
        }
        int segs = packet.length / 255 + 1;
        if (pageSegments + segs > MAX_SEGMENTS) flushPage(0x00);
        pagePackets.add(packet);
        pageSegments += segs;
        granule += samples;
        packets++;
        if (granule - pageStartGranule >= FLUSH_SAMPLES) flushPage(0x00);
    }

    /** Seconds of audio written so far. */
    public double seconds() {
        return granule / 48000.0;
    }

    public long packets() {
        return packets;
    }

    public long skipped() {
        return skipped;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            if (pagePackets.isEmpty()) {
                // An empty end-of-stream page keeps the file well formed.
                writePage(new ArrayList<>(), granule, 0x04);
            } else {
                flushPage(0x04);
            }
            out.getFD().sync();
        } finally {
            out.close();
        }
    }

    private void flushPage(int flags) throws IOException {
        if (pagePackets.isEmpty()) return;
        writePage(pagePackets, granule, flags);
        pagePackets.clear();
        pageSegments = 0;
        pageStartGranule = granule;
    }

    private void writePage(List<byte[]> pkts, long granulePos, int flags) throws IOException {
        ByteArrayOutputStream segTable = new ByteArrayOutputStream();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] p : pkts) {
            int len = p.length;
            while (len >= 255) {
                segTable.write(255);
                len -= 255;
            }
            segTable.write(len);
            body.write(p, 0, p.length);
        }
        byte[] segs = segTable.toByteArray();
        byte[] page = new byte[27 + segs.length + body.size()];
        page[0] = 'O'; page[1] = 'g'; page[2] = 'g'; page[3] = 'S';
        page[4] = 0;
        page[5] = (byte) flags;
        putLong(page, 6, granulePos);
        putInt(page, 14, serial);
        putInt(page, 18, sequence++);
        // bytes 22-25: CRC, filled in below
        page[26] = (byte) segs.length;
        System.arraycopy(segs, 0, page, 27, segs.length);
        byte[] b = body.toByteArray();
        System.arraycopy(b, 0, page, 27 + segs.length, b.length);
        putInt(page, 22, OggCrc.compute(page));
        out.write(page);
        out.flush();
    }

    private static byte[] opusHead(int inputSampleRate) {
        byte[] h = new byte[19];
        System.arraycopy("OpusHead".getBytes(StandardCharsets.US_ASCII), 0, h, 0, 8);
        h[8] = 1;                         // version
        h[9] = 1;                         // mono
        // pre-skip (10-11) = 0: packets come straight from the pendant's encoder
        putInt(h, 12, inputSampleRate);
        // output gain (16-17) = 0, mapping family (18) = 0
        return h;
    }

    private static byte[] opusTags(Map<String, String> tags) {
        ByteArrayOutputStream t = new ByteArrayOutputStream();
        byte[] vendor = "earshot".getBytes(StandardCharsets.UTF_8);
        t.writeBytes("OpusTags".getBytes(StandardCharsets.US_ASCII));
        t.writeBytes(le32(vendor.length));
        t.writeBytes(vendor);
        t.writeBytes(le32(tags == null ? 0 : tags.size()));
        if (tags != null) {
            for (Map.Entry<String, String> e : tags.entrySet()) {
                byte[] c = (e.getKey() + "=" + e.getValue()).getBytes(StandardCharsets.UTF_8);
                t.writeBytes(le32(c.length));
                t.writeBytes(c);
            }
        }
        return t.toByteArray();
    }

    private static byte[] le32(int v) {
        byte[] b = new byte[4];
        putInt(b, 0, v);
        return b;
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }

    private static void putLong(byte[] b, int off, long v) {
        for (int i = 0; i < 8; i++) b[off + i] = (byte) (v >>> (8 * i));
    }

    /** Ogg's CRC-32: polynomial 0x04C11DB7, no reflection, zero init, no final XOR. */
    static final class OggCrc {
        private static final int[] TABLE = new int[256];

        static {
            for (int i = 0; i < 256; i++) {
                int r = i << 24;
                for (int j = 0; j < 8; j++) {
                    r = (r & 0x80000000) != 0 ? (r << 1) ^ 0x04C11DB7 : r << 1;
                }
                TABLE[i] = r;
            }
        }

        static int compute(byte[] data) {
            int crc = 0;
            for (byte d : data) {
                crc = (crc << 8) ^ TABLE[((crc >>> 24) ^ (d & 0xFF)) & 0xFF];
            }
            return crc;
        }
    }
}
