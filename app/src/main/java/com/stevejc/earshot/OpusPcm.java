package com.stevejc.earshot;

import android.media.MediaCodec;
import android.media.MediaFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** The pendant's Opus packets to 16 kHz audio, with Android's own decoder. Use from one thread. */
final class OpusPcm {

    interface Sink {
        void onPcm(short[] pcm, int n);
    }

    private final Sink sink;
    private final MediaCodec codec;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private Downsampler down;
    private int channels = 1;
    private long ptsUs = 0;

    OpusPcm(Sink sink) throws IOException {
        this.sink = sink;
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48000, 1);
        // The decoder wants what an Ogg file would start with: OpusHead, then skip and pre-roll in nanoseconds.
        ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        head.put("OpusHead".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 1)
                .putShort((short) 0).putInt(16000).putShort((short) 0).put((byte) 0);
        head.flip();
        f.setByteBuffer("csd-0", head);
        f.setByteBuffer("csd-1", nanos(0));
        f.setByteBuffer("csd-2", nanos(80_000_000L));
        codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
        try {
            codec.configure(f, null, null, 0);
            codec.start();
        } catch (RuntimeException e) {
            codec.release();
            throw e;
        }
    }

    private static ByteBuffer nanos(long v) {
        ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(v);
        b.flip();
        return b;
    }

    void decode(byte[] packet) {
        int i = codec.dequeueInputBuffer(20_000);
        if (i >= 0) {
            ByteBuffer in = codec.getInputBuffer(i);
            in.clear();
            in.put(packet);
            codec.queueInputBuffer(i, 0, packet.length, ptsUs, 0);
            ptsUs += Math.max(0, OpusToc.samples48k(packet)) * 1000L / 48;
        }
        int o;
        while ((o = codec.dequeueOutputBuffer(info, 0)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat f = codec.getOutputFormat();
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                down = new Downsampler(f.getInteger(MediaFormat.KEY_SAMPLE_RATE));
            } else if (o >= 0) {
                if (info.size > 0) deliver(codec.getOutputBuffer(o));
                codec.releaseOutputBuffer(o, false);
            }
        }
    }

    private void deliver(ByteBuffer b) {
        b.position(info.offset).limit(info.offset + info.size);
        java.nio.ShortBuffer s = b.order(ByteOrder.nativeOrder()).asShortBuffer();
        int n = s.remaining() / channels;
        short[] in = new short[n];
        for (int i = 0; i < n; i++) in[i] = s.get(i * channels);
        if (down == null) down = new Downsampler(48000);
        short[] out = new short[n + 1];
        sink.onPcm(out, down.run(in, n, out));
    }

    void close() {
        try {
            codec.stop();
        } catch (RuntimeException ignored) {
            // releasing is what matters
        }
        codec.release();
    }
}
