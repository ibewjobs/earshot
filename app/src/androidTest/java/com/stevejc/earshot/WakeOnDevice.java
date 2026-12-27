package com.stevejc.earshot;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the wake listener on a phone or emulator with recorded pendant packets.
 * Put the model files in files/wake and the packets (tools/pure-java-tests/
 * extract_packets.py) in files/packets.bin, then:
 *   adb shell am instrument -w com.stevejc.earshot.test/com.stevejc.earshot.WakeOnDevice
 */
public final class WakeOnDevice extends Instrumentation {

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        StringBuilder log = new StringBuilder();
        AtomicInteger started = new AtomicInteger(), clips = new AtomicInteger();
        try {
            File dir = getTargetContext().getFilesDir();
            ChunkStore store = new ChunkStore(new File(dir, "wake-test"));
            WakeListener w = new WakeListener(store, new WakeListener.Listener() {
                @Override public void onStarted(boolean byButton) { started.incrementAndGet(); }
                @Override public void onFinished(File clip) { if (clip != null) clips.incrementAndGet(); }
                @Override public void onError(String m, Exception e) { log.append(m).append(": ").append(e).append('\n'); Log.e("Earshot", m, e); }
            });
            w.useModel(new File(dir, "wake"));
            long t = 1_800_000_000_000L, audio = 0, begin = System.nanoTime();
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(new File(dir, "packets.bin"))))) {
                while (in.available() > 0) {
                    byte[] b = new byte[Short.reverseBytes(in.readShort()) & 0xFFFF];
                    in.readFully(b);
                    audio += OpusToc.samples48k(b) / 48;
                    w.frame(20, b, t + audio);
                    while (audio - (System.nanoTime() - begin) / 1_000_000 * 8 > 2000) Thread.sleep(5);   // 8 times real time
                }
            }
            Thread.sleep(4000);
            long cpu = android.os.Process.getElapsedCpuTime();
            w.stop();
            Thread.sleep(1000);
            log.append(started.get()).append(" heard, ").append(clips.get()).append(" clips from ").append(audio / 1000).append(" s of audio; ")
                    .append(cpu / 10 / Math.max(1, audio / 1000)).append("% of one core at normal speed; state ").append(Status.wakeState);
            for (File f : store.pending()) log.append("\n").append(f.getName()).append(' ').append(f.length());
        } catch (Exception e) {
            log.append("FAILED ").append(e);
        }
        result.putString(REPORT_KEY_STREAMRESULT, "\n" + log + "\n");
        finish(Activity.RESULT_OK, result);
    }
}
