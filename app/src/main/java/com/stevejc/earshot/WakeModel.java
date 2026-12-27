package com.stevejc.earshot;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/**
 * The wake-phrase model files. They come from your own server, not with the app:
 * the "hey jarvis" model's licence doesn't allow commercial use, and this way a
 * better one needs no new app. The server's /wake/list has a line per file,
 * "sha256 size name", and "threshold 0.5". No Android in here.
 */
public final class WakeModel {

    public static final String MEL = "melspectrogram.onnx", EMB = "embedding_model.onnx", WORD = "hey_jarvis.onnx";
    private static final long MAX_BYTES = 20_000_000;

    private WakeModel() {}

    public static boolean ready(File dir) {
        return new File(dir, "list").exists() && new File(dir, MEL).exists() && new File(dir, EMB).exists() && new File(dir, WORD).exists();
    }

    public static float threshold(File dir) {
        try {
            for (String l : Files.readAllLines(new File(dir, "list").toPath())) {
                if (l.startsWith("threshold ")) return Math.max(0.2f, Math.min(0.95f, Float.parseFloat(l.substring(10).trim())));
            }
        } catch (IOException | NumberFormatException e) {
            // the default below
        }
        return 0.5f;
    }

    /** Fetches what's new. Returns true if anything changed; throws with a message fit to show. */
    public static boolean fetch(File dir, String baseUrl, String token) throws IOException {
        dir.mkdirs();
        String base = baseUrl.replaceAll("/+$", "") + "/wake/";
        String list = new String(get(base + "list", token, 10_000), StandardCharsets.UTF_8);
        File saved = new File(dir, "list");
        if (ready(dir) && list.equals(new String(Files.readAllBytes(saved.toPath()), StandardCharsets.UTF_8))) return false;
        boolean mel = false, emb = false, word = false;
        saved.delete();   // until everything below is in place, the set isn't ready
        for (String l : list.split("\n")) {
            String[] p = l.trim().split("\\s+");
            if (p.length != 3) continue;
            String name = p[2];
            if (!name.equals(MEL) && !name.equals(EMB) && !name.equals(WORD)) continue;
            File f = new File(dir, name);
            if (!f.exists() || !Uploader.sha256(f).equals(p[0].toLowerCase(Locale.US))) {
                File tmp = new File(dir, name + ".part");
                try (FileOutputStream o = new FileOutputStream(tmp)) {
                    o.write(get(base + name, token, MAX_BYTES));
                }
                if (!Uploader.sha256(tmp).equals(p[0].toLowerCase(Locale.US))) {
                    tmp.delete();
                    throw new IOException("a model file arrived damaged");
                }
                if (!tmp.renameTo(f)) throw new IOException("couldn't store a model file");
            }
            mel |= name.equals(MEL);
            emb |= name.equals(EMB);
            word |= name.equals(WORD);
        }
        if (!mel || !emb || !word) throw new IOException("the server doesn't have the model files");
        Files.write(saved.toPath(), list.getBytes(StandardCharsets.UTF_8));
        return true;
    }

    private static byte[] get(String address, String token, long max) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        try {
            c.setConnectTimeout(15_000);
            c.setReadTimeout(60_000);
            c.setRequestProperty("Authorization", "Bearer " + token);
            int code = c.getResponseCode();
            if (code == 404) throw new IOException("the server doesn't have the model files");
            if (code != 200) throw new IOException("the server answered HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                byte[] b = in.readNBytes((int) max + 1);
                if (b.length > max) throw new IOException("a model file is too big");
                return b;
            }
        } finally {
            c.disconnect();
        }
    }
}
