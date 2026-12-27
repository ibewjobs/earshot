package com.stevejc.earshot;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Where audio lives on the phone. A chunk is written in recording/ with a .part
 * suffix and moved to outbox/ when it closes; the uploader only ever touches
 * outbox/. Names carry the source and UTC start time, e.g.
 * pendant_20261129T160502Z.ogg or phone_20261129T160502Z.ogg.
 */
public final class ChunkStore {

    public static final String PART = ".part";

    private final File recording;
    private final File outbox;

    public ChunkStore(File root) {
        recording = new File(root, "recording");
        outbox = new File(root, "outbox");
        recording.mkdirs();
        outbox.mkdirs();
    }

    /** A new in-progress file for a chunk starting now. */
    public File newPart(String source, String ext, long startMillis) {
        String name = source + "_" + stamp(startMillis) + "." + ext;
        File f = new File(recording, name + PART);
        int n = 1;
        while (f.exists() || new File(outbox, name).exists()) {
            name = source + "_" + stamp(startMillis) + "-" + (n++) + "." + ext;
            f = new File(recording, name + PART);
        }
        return f;
    }

    /** Moves a finished chunk to the outbox. Chunks under minBytes are discarded. */
    public File publish(File part, long minBytes) throws IOException {
        if (!part.exists()) return null;
        if (part.length() < minBytes) {
            part.delete();
            return null;
        }
        String name = part.getName();
        if (name.endsWith(PART)) name = name.substring(0, name.length() - PART.length());
        File dest = new File(outbox, name);
        if (!part.renameTo(dest)) throw new IOException("could not move " + part + " to outbox");
        return dest;
    }

    /**
     * After a crash or reboot, moves leftover .part files to the outbox so no
     * audio is stranded. WAV headers are repaired; Ogg files decode as they are.
     */
    public int recoverParts(long minBytes) {
        int moved = 0;
        File[] parts = recording.listFiles((d, n) -> n.endsWith(PART));
        if (parts == null) return 0;
        for (File p : parts) {
            try {
                if (p.getName().endsWith(".wav" + PART)) WavWriter.repair(p);
                if (publish(p, minBytes) != null) moved++;
            } catch (IOException ignored) {
                // leave it; the next start tries again
            }
        }
        return moved;
    }

    /** A request to Jarvis, rather than part of the day's recording. */
    public static boolean isRequest(String name) {
        return name.startsWith("jarvis_") || name.startsWith("ask_");
    }

    /** Ready chunks: requests first, then oldest first. */
    public File[] pending() {
        File[] files = outbox.listFiles((d, n) -> !n.startsWith("."));
        if (files == null) return new File[0];
        Arrays.sort(files, Comparator.comparing(File::getName, ChunkStore::byStamp));
        return files;
    }

    public long pendingBytes() {
        long total = 0;
        for (File f : pending()) total += f.length();
        return total;
    }

    static String stamp(long millis) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(millis));
    }

    /**
     * Orders by the timestamp after the first underscore, so sources interleave
     * by time; same-second collisions (name-1, name-2) follow the original.
     */
    static int byStamp(String a, String b) {
        if (isRequest(a) != isRequest(b)) return isRequest(a) ? -1 : 1;
        int c = stampOf(a).compareTo(stampOf(b));
        if (c != 0) return c;
        c = Integer.compare(a.length(), b.length());
        return c != 0 ? c : a.compareTo(b);
    }

    private static String stampOf(String name) {
        int start = name.indexOf('_') + 1;
        int end = name.indexOf('Z', start);
        return end > start ? name.substring(start, end + 1) : name.substring(start);
    }
}
