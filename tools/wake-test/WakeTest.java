import com.stevejc.earshot.*;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/**
 * Runs the app's own detector over raw 16 kHz mono 16-bit audio on a computer.
 * Args: <model folder> <threshold> <file.pcm>...  Prints a line per file:
 * name, requests as start-end seconds, share of audio the detector worked on.
 * With threshold "raw", prints every 80 ms score instead, to compare with Python.
 */
public class WakeTest {
    public static void main(String[] a) throws Exception {
        File m = new File(a[0]);
        for (int f = 2; f < a.length; f++) {
            ShortBuffer b = ByteBuffer.wrap(Files.readAllBytes(Path.of(a[f]))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            short[] x = new short[b.remaining() + 16000 * 3];
            b.get(x, 0, b.remaining());
            try (WakeDetector d = new WakeDetector(new File(m, "melspectrogram.onnx"), new File(m, "embedding_model.onnx"), new File(m, "hey_jarvis_v0.1.onnx"))) {
                StringBuilder out = new StringBuilder(new File(a[f]).getName());
                if (a[1].equals("raw")) {
                    for (int i = 0; i + 1280 <= x.length; i += 1280) out.append(' ').append(d.accept(Arrays.copyOfRange(x, i, i + 1280)));
                    System.out.println(out);
                    continue;
                }
                WakeStream s = new WakeStream(d::accept, new CommandCapture(Float.parseFloat(a[1])));
                double start = -1;
                for (int i = 0; i + 320 <= x.length; i += 320) {        // 20 ms at a time, like the pendant
                    long now = (i + 320) / 16;
                    CommandCapture.Event e = s.accept(Arrays.copyOfRange(x, i, i + 320), 320, now);
                    if (e == CommandCapture.Event.ENDED || e == CommandCapture.Event.RESTARTED) out.append(String.format(Locale.US, " %.1f-%.1f", start, now / 1000.0));
                    if (e == CommandCapture.Event.STARTED || e == CommandCapture.Event.RESTARTED) start = now / 1000.0;
                }
                System.out.println(out + String.format(Locale.US, " | worked on %.0f%%", 100 * s.workShare()));
            }
        }
    }
}
