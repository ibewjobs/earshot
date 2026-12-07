package com.stevejc.earshot;

/** Reads an Opus packet's TOC byte (RFC 6716 section 3.1) to get its duration. */
public final class OpusToc {

    private OpusToc() {}

    /** Duration of the packet in 48 kHz samples, or -1 if the packet is malformed. */
    public static int samples48k(byte[] packet) {
        if (packet == null || packet.length < 1) return -1;
        int toc = packet[0] & 0xFF;
        int config = toc >> 3;
        int frame;                       // one frame, in 48 kHz samples
        if (config < 12) {               // SILK: 10, 20, 40, 60 ms
            frame = new int[]{480, 960, 1920, 2880}[config & 3];
        } else if (config < 16) {        // Hybrid: 10, 20 ms
            frame = (config & 1) == 0 ? 480 : 960;
        } else {                         // CELT: 2.5, 5, 10, 20 ms
            frame = new int[]{120, 240, 480, 960}[config & 3];
        }
        int frames;
        switch (toc & 3) {
            case 0: frames = 1; break;
            case 1:
            case 2: frames = 2; break;
            default:
                if (packet.length < 2) return -1;
                frames = packet[1] & 0x3F;
                if (frames == 0) return -1;
        }
        int total = frame * frames;
        return total > 5760 ? -1 : total;   // 120 ms is the most a packet may hold
    }
}
