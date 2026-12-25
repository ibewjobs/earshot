import com.stevejc.earshot.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests for the parts of the app that don't touch Android: frame reassembly,
 * Opus duration parsing, the Ogg writer, the WAV writer and chunk rotation.
 * Run: tools/pure-java-tests/run.sh <packets.bin> <outdir>
 * packets.bin holds real Opus packets (u16 length + bytes) made by ffmpeg.
 */
public class TestMain {
    static int failures = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) throws Exception {
        List<byte[]> packets = readPackets(args[0]);
        File outDir = new File(args[1]);
        outDir.mkdirs();

        testToc();
        testAssemblerFragmentsAndWrap(packets);
        testAssemblerLoss(packets);
        testOggRoundTrip(packets, new File(outDir, "roundtrip.ogg"));
        testWav(new File(outDir, "test.wav"));
        testRecorderRotation(packets, new File(outDir, "store"));
        testRecoverParts(new File(outDir, "recover"));
        testServerAddress();
        testUploadWatch();

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    static void testToc() {
        check(OpusToc.samples48k(new byte[]{(byte) (16 << 3)}) == 120, "CELT 2.5 ms");
        check(OpusToc.samples48k(new byte[]{(byte) ((31) << 3)}) == 960, "CELT 20 ms");
        check(OpusToc.samples48k(new byte[]{(byte) ((30) << 3)}) == 480, "CELT 10 ms");
        check(OpusToc.samples48k(new byte[]{(byte) ((9) << 3 | 1)}) == 1920, "SILK 20 ms x2");
        check(OpusToc.samples48k(new byte[]{(byte) ((8) << 3 | 3), 3}) == 1440, "SILK 10 ms x3 (code 3)");
        check(OpusToc.samples48k(new byte[]{(byte) ((3) << 3 | 3), 3}) == -1, "over 120 ms rejected");
        check(OpusToc.samples48k(new byte[]{(byte) (8 << 3 | 3)}) == -1, "code 3 without count rejected");
        check(OpusToc.samples48k(new byte[0]) == -1, "empty rejected");
    }

    /** Splits each packet into notifications of at most mtuPayload bytes, Omi-style. */
    static List<byte[]> toNotifications(List<byte[]> packets, int mtuPayload, int startCounter) {
        List<byte[]> out = new ArrayList<>();
        int counter = startCounter;
        for (byte[] p : packets) {
            int idx = 0;
            for (int off = 0; off < p.length; off += mtuPayload) {
                int n = Math.min(mtuPayload, p.length - off);
                byte[] v = new byte[n + 3];
                v[0] = (byte) counter;
                v[1] = (byte) (counter >> 8);
                v[2] = (byte) idx++;
                System.arraycopy(p, off, v, 3, n);
                out.add(v);
                counter = (counter + 1) & 0xFFFF;
            }
        }
        return out;
    }

    static void testAssemblerFragmentsAndWrap(List<byte[]> packets) {
        for (int mtu : new int[]{244, 30}) {
            List<byte[]> got = new ArrayList<>();
            OmiFrameAssembler a = new OmiFrameAssembler(got::add);
            for (byte[] v : toNotifications(packets, mtu, 65000)) a.accept(v);
            a.flush();
            boolean same = got.size() == packets.size();
            for (int i = 0; same && i < got.size(); i++) same = Arrays.equals(got.get(i), packets.get(i));
            check(same && a.lostCount() == 0,
                    "assembler rebuilds " + packets.size() + " frames across counter wrap, payload " + mtu);
        }
    }

    static void testAssemblerLoss(List<byte[]> packets) {
        List<byte[]> notes = toNotifications(packets.subList(0, 200), 30, 0);
        notes.remove(50);    // drop a fragment mid-frame
        List<byte[]> got = new ArrayList<>();
        OmiFrameAssembler a = new OmiFrameAssembler(got::add);
        for (byte[] v : notes) a.accept(v);
        a.flush();
        boolean allValid = true;
        Set<String> originals = new HashSet<>();
        for (byte[] p : packets) originals.add(Base64.getEncoder().encodeToString(p));
        for (byte[] g : got) allValid &= originals.contains(Base64.getEncoder().encodeToString(g));
        check(a.lostCount() >= 1 && allValid && got.size() >= 197 && got.size() < 200,
                "lost fragment drops only the damaged frame (" + got.size() + "/200, lost=" + a.lostCount() + ")");
    }

    static void testOggRoundTrip(List<byte[]> packets, File f) throws IOException {
        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("SOURCE", "pendant");
        try (OggOpusWriter w = new OggOpusWriter(f, 16000, tags)) {
            for (byte[] p : packets) w.writePacket(p);
            w.writePacket(new byte[0]);
            check(w.skipped() == 1, "malformed packet skipped");
            check(Math.abs(w.seconds() - packets.size() * 0.01) < 0.001, "duration from TOC = " + w.seconds() + " s");
        }
        check(f.length() > 1000, "ogg written (" + f.length() + " bytes)");
    }

    static void testWav(File f) throws IOException {
        try (WavWriter w = new WavWriter(f, 8000)) {
            byte[] mu = new byte[8000];
            Arrays.fill(mu, (byte) 0xFF);   // mu-law silence
            w.writeMulaw(mu, 0, mu.length);
            check(Math.abs(w.seconds() - 1.0) < 1e-9, "mu-law 1 s");
        }
        check(f.length() == 44 + 16000, "wav size");
        check(WavWriter.mulawToLinear((byte) 0xFF) == 0, "mu-law 0xFF -> 0");
        check(WavWriter.mulawToLinear((byte) 0x00) == -32124, "mu-law 0x00 -> -32124");
    }

    static void testRecorderRotation(List<byte[]> packets, File root) {
        ChunkStore store = new ChunkStore(root);
        AtomicLong now = new AtomicLong(1_795_968_000_000L);
        List<File> published = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        PendantRecorder r = new PendantRecorder(store, 5_000, now::get, new PendantRecorder.Listener() {
            public void onChunkPublished(File file) { published.add(file); }
            public void onError(String m, Exception e) { errors.add(m + ": " + e); }
        });
        r.setCodec(20, "AA:BB");
        List<byte[]> notes = toNotifications(packets, 244, 0);
        // 12 s of audio at real time, ticking each second; then a 5 s silence gap, then 2 s more.
        int i = 0;
        for (; i < notes.size(); i++) {
            r.onNotification(notes.get(i));
            now.addAndGet(10);
            if (i % 100 == 0) r.tick();
        }
        now.addAndGet(PendantRecorder.GAP_MILLIS + 1000);
        r.tick();
        int beforeGap = published.size();
        for (int j = 0; j < 200; j++) {
            r.onNotification(notes.get(j));
            now.addAndGet(10);
        }
        r.close();
        check(errors.isEmpty(), "no recorder errors " + errors);
        check(beforeGap == 3, "12 s split into 5 s chunks + gap close = 3 files (got " + beforeGap + ")");
        check(published.size() == 4, "audio after gap becomes its own chunk (total " + published.size() + ")");
        check(store.pending().length == 4 && store.pending()[0].getName().startsWith("pendant_20261"),
                "chunks in outbox, oldest first: " + (store.pending().length > 0 ? store.pending()[0].getName() : "-"));
    }

    static void testRecoverParts(File root) throws IOException {
        ChunkStore store = new ChunkStore(root);
        File p = store.newPart("pendant", "wav", 0);
        try (FileOutputStream o = new FileOutputStream(p)) {
            o.write(new byte[44]);
            o.write(new byte[44]);  // header claims nothing; data follows
        }
        // Give it a real header with zero sizes and a rate.
        try (RandomAccessFile f = new RandomAccessFile(p, "rw")) {
            f.write(waveHeader16k());
        }
        File tiny = store.newPart("phone", "ogg", 1000);
        Files.write(tiny.toPath(), new byte[10]);
        int moved = store.recoverParts(40);
        check(moved == 1 && store.pending().length == 1, "recovered one part, discarded the tiny one");
    }

    static boolean refused(Runnable r) {
        try {
            r.run();
            return false;
        } catch (IllegalArgumentException e) {
            return e.getMessage() != null && !e.getMessage().isEmpty();
        }
    }

    static void testServerAddress() {
        String want = "https://stt.example.com";
        for (String typed : new String[]{want, " " + want + "/ ", "stt.example.com", want + "/health", want + "/upload/"}) {
            check(ServerAddress.clean(typed).equals(want), "address tidied: '" + typed + "'");
        }
        check(ServerAddress.clean("https://example.com:8443/earshot/").equals("https://example.com:8443/earshot"), "port and path kept");
        for (String bad : new String[]{"", "   ", null, "http://stt.example.com", "https://", "https://two words.com", "ftp://x.com"}) {
            check(refused(() -> ServerAddress.clean(bad)), "address refused: '" + bad + "'");
        }
        check(ServerAddress.cleanToken(" ab12\n cd ").equals("ab12cd"), "token without the pasted whitespace");
        check(refused(() -> ServerAddress.cleanToken(" ")) && refused(() -> ServerAddress.cleanToken("ab\u2026")), "blank or odd token refused");
    }

    static void testUploadWatch() {
        long min = 60_000L, t = 1_000_000L;
        UploadWatch w = new UploadWatch();
        check(w.check(t, 0, UploadWatch.NOT_SET) == null, "nothing waiting, no alert");
        String now = w.check(t, 3, UploadWatch.NOT_SET);
        check(now != null && now.startsWith("3 recordings are waiting") && now.contains("Settings"), "server not set: alert at once: " + now);

        w = new UploadWatch();
        check(w.check(t, 1, "HTTP 502") == null && w.check(t + 29 * min, 4, "HTTP 502") == null, "a short outage stays quiet");
        check(w.check(t + 30 * min, 4, "HTTP 502") != null, "alert after 30 minutes");
        check(w.check(t + 31 * min, 4, UploadWatch.OFFLINE) != null, "still blocked for another reason: still alerting");
        check(w.check(t + 32 * min, 4, "") == null, "an upload got through: alert clears");
        check(w.check(t + 33 * min, 4, "HTTP 502") == null, "the 30 minutes start again");

        w = new UploadWatch();
        w.check(t, 9, UploadWatch.WIFI_ONLY);
        check(w.check(t + 11 * 60 * min, 9, UploadWatch.WIFI_ONLY) == null && w.check(t + 12 * 60 * min, 9, UploadWatch.WIFI_ONLY) != null,
                "Wi-Fi only waits 12 hours");
        check(UploadWatch.fixInSettings(UploadWatch.BAD_TOKEN) && !UploadWatch.fixInSettings("HTTP 502"), "which problems open Settings");
    }

    static byte[] waveHeader16k() {
        try {
            File t = File.createTempFile("hdr", ".wav");
            new WavWriter(t, 16000).close();
            byte[] h = Files.readAllBytes(t.toPath());
            t.delete();
            return h;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<byte[]> readPackets(String path) throws IOException {
        List<byte[]> out = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(path)))) {
            while (in.available() > 0) {
                int len = Short.reverseBytes(in.readShort()) & 0xFFFF;
                byte[] b = new byte[len];
                in.readFully(b);
                out.add(b);
            }
        }
        return out;
    }
}
